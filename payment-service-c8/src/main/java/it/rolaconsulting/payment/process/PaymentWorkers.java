package it.rolaconsulting.payment.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.exception.CamundaError;
import it.rolaconsulting.payment.bank.FakeBank;
import it.rolaconsulting.payment.bank.Iban;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The Camunda 7 delegates and bean expressions as job workers. The engine no longer shares a transaction with
 * this database: every write is keyed by the job key, so a job delivered twice writes once.
 */
@Component
public class PaymentWorkers {

    private static final Logger log = LoggerFactory.getLogger(PaymentWorkers.class);

    private final JdbcClient jdbc;
    private final FakeBank bank;

    PaymentWorkers(JdbcClient jdbc, FakeBank bank) {
        this.jdbc = jdbc;
        this.bank = bank;
    }

    /** Was {@code ${validateBankAccount}} (JavaDelegate). */
    @JobWorker(type = "validate-bank-account")
    public Map<String, Object> validateBankAccount(@Variable String claimNumber, @Variable String bankAccount) {
        String account = Iban.normalize(bankAccount);
        boolean valid = Iban.isValidPolish(account);
        log.info("Payout {}: bank account {} {}", claimNumber, Iban.mask(account), valid ? "valid" : "missing or invalid");
        Map<String, Object> result = new HashMap<>();
        result.put("bankAccount", account);
        result.put("accountValid", valid);
        return result;
    }

    /** Was {@code ${bookPayout}}. */
    @JobWorker(type = "book-payout")
    public void bookPayout(ActivatedJob job, @Variable String claimNumber, @Variable String paymentId,
                           @Variable long amountMinor) {
        ledger(job.getKey(), claimNumber, paymentId, "BOOKING", amountMinor);
    }

    /** Was {@code ${reverseBooking}}: compensation handler of "Book payout". */
    @JobWorker(type = "reverse-booking")
    public void reverseBooking(ActivatedJob job, @Variable String claimNumber, @Variable String paymentId,
                               @Variable long amountMinor) {
        ledger(job.getKey(), claimNumber, paymentId, "REVERSAL", -amountMinor);
        log.info("Payout {}: booking reversed", claimNumber);
    }

    private void ledger(long jobKey, String claimNumber, String paymentId, String kind, long amountMinor) {
        jdbc.sql("""
                        INSERT INTO ledger_entry (claim_number, payment_id, kind, amount_minor, job_key)
                        VALUES (:claimNumber, :paymentId, :kind, :amountMinor, :jobKey)
                        ON CONFLICT (job_key) DO NOTHING
                        """)
                .param("claimNumber", claimNumber).param("paymentId", paymentId).param("kind", kind)
                .param("amountMinor", amountMinor).param("jobKey", jobKey)
                .update();
    }

    /**
     * Was {@code ${executeTransfer}} with {@code asyncBefore} and {@code R3/PT10S}: service tasks are always
     * asynchronous in Camunda 8, retries are on the task, the backoff here. A rejection is a BPMN error; its
     * message becomes the variable the Camunda 7 model set with {@code camunda:errorMessageVariable}.
     */
    @JobWorker(type = "execute-transfer", retryBackoff = 10_000)
    public Map<String, Object> executeTransfer(ActivatedJob job, @Variable String paymentId,
                                               @Variable String bankAccount, @Variable long amountMinor) {
        try {
            // one reference per attempt to pay: a retried job reuses it, a new account after a rejection does not
            String transferId = bank.transfer(bankAccount, amountMinor, paymentId + "-" + job.getKey());
            return Map.of("transferId", transferId);
        } catch (FakeBank.TransferRejectedException e) {
            throw CamundaError.bpmnError("TRANSFER_REJECTED", e.getMessage(), Map.of("transferRejection", e.getMessage()));
        }
    }

    /** Was the expression {@code ${approvalReminder.send(execution)}}. */
    @JobWorker(type = "remind-treasury")
    public Map<String, Object> remindTreasury(@Variable String claimNumber, @Variable Integer approvalRemindersSent) {
        int count = approvalRemindersSent == null ? 1 : approvalRemindersSent + 1;
        log.info("Payout {}: approval still pending, reminder {} to treasury", claimNumber, count);
        return Map.of("approvalRemindersSent", count);
    }
}
