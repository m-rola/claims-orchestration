package it.rolaconsulting.payment.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.exception.CamundaError;
import it.rolaconsulting.payment.bank.FakeBank;
import it.rolaconsulting.payment.bank.Iban;
import it.rolaconsulting.payment.demo.FaultSwitch;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The Camunda 7 delegates and bean expressions as job workers. The engine no longer shares a transaction with
 * this database, and a job can arrive twice. Every write that moves money is keyed by the payout's business
 * identity, payment id and attempt, not by the job key: a redelivered job keeps its key, but a step run again
 * (an operator moving the token back in Operate, a recreated instance) gets a new job with a new key.
 */
@Component
public class PaymentWorkers {

    private static final Logger log = LoggerFactory.getLogger(PaymentWorkers.class);

    private final JdbcClient jdbc;
    private final FakeBank bank;
    private final FaultSwitch faults;

    PaymentWorkers(JdbcClient jdbc, FakeBank bank, FaultSwitch faults) {
        this.jdbc = jdbc;
        this.bank = bank;
        this.faults = faults;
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
                           @Variable Integer paymentAttempt, @Variable long amountMinor) {
        ledger(job.getKey(), claimNumber, paymentId, attempt(paymentAttempt), "BOOKING", amountMinor);
    }

    /** Was {@code ${reverseBooking}}: compensation handler of "Book payout". */
    @JobWorker(type = "reverse-booking")
    public void reverseBooking(ActivatedJob job, @Variable String claimNumber, @Variable String paymentId,
                               @Variable Integer paymentAttempt, @Variable long amountMinor) {
        ledger(job.getKey(), claimNumber, paymentId, attempt(paymentAttempt), "REVERSAL", -amountMinor);
        log.info("Payout {}: booking reversed", claimNumber);
    }

    /**
     * The attempt starts at 1 and goes up only when someone enters new bank details after a rejection or an
     * invalid account (output mapping of "Collect bank details"), so it is the same for every run of one
     * attempt, whatever the job.
     */
    static int attempt(Integer paymentAttempt) {
        return paymentAttempt == null ? 1 : paymentAttempt;
    }

    /** The job key is kept for tracing only; one booking and one reversal per payment attempt. */
    private void ledger(long jobKey, String claimNumber, String paymentId, int attempt, String kind, long amountMinor) {
        jdbc.sql("""
                        INSERT INTO ledger_entry (claim_number, payment_id, payment_attempt, kind, amount_minor, job_key)
                        VALUES (:claimNumber, :paymentId, :attempt, :kind, :amountMinor, :jobKey)
                        ON CONFLICT (payment_id, payment_attempt, kind) DO NOTHING
                        """)
                .param("claimNumber", claimNumber).param("paymentId", paymentId).param("attempt", attempt)
                .param("kind", kind).param("amountMinor", amountMinor).param("jobKey", jobKey)
                .update();
    }

    /**
     * Was {@code ${executeTransfer}} with {@code asyncBefore} and {@code R3/PT10S}: service tasks are always
     * asynchronous in Camunda 8, retries are on the task, the backoff here. A rejection is a BPMN error; its
     * message becomes the variable the Camunda 7 model set with {@code camunda:errorMessageVariable}.
     */
    @JobWorker(type = "execute-transfer", retryBackoff = 10_000)
    public Map<String, Object> executeTransfer(@Variable String paymentId, @Variable Integer paymentAttempt,
                                               @Variable String bankAccount, @Variable long amountMinor) {
        try {
            // one reference per attempt to pay: any job of the same attempt reuses it, new bank details do not
            String transferId = bank.transfer(bankAccount, amountMinor, paymentId + "-" + attempt(paymentAttempt));
            if (faults.crashAfterTransfer()) {
                // demo only: the worker dies after the bank said yes, before the job completes; Zeebe delivers it again
                throw new FaultSwitch.InjectedFault("Injected fault: worker crashed after transfer " + transferId);
            }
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
