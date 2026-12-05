package it.rolaconsulting.payment.process;

import it.rolaconsulting.payment.bank.FakeBank;
import it.rolaconsulting.payment.bank.Iban;
import org.camunda.bpm.engine.delegate.BpmnError;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The Java delegates of the payment process, referenced from the BPMN as {@code ${validateBankAccount}} etc.
 * They run inside the engine's transaction: the ledger rows commit or roll back together with the process state.
 */
public final class PaymentDelegates {

    private static final Logger log = LoggerFactory.getLogger(PaymentDelegates.class);

    private PaymentDelegates() {
    }

    @Component("validateBankAccount")
    public static class ValidateBankAccount implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            String account = Iban.normalize((String) execution.getVariable("bankAccount"));
            boolean valid = Iban.isValidPolish(account);
            execution.setVariable("bankAccount", account);
            execution.setVariable("accountValid", valid);
            log.info("Payout {}: bank account {} {}", execution.getBusinessKey(), Iban.mask(account),
                    valid ? "valid" : "missing or invalid");
        }
    }

    @Component("bookPayout")
    public static class BookPayout implements JavaDelegate {
        private final JdbcTemplate jdbc;

        public BookPayout(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public void execute(DelegateExecution execution) {
            jdbc.update("INSERT INTO ledger_entry (claim_number, payment_id, kind, amount_minor) VALUES (?, ?, 'BOOKING', ?)",
                    execution.getBusinessKey(), execution.getVariable("paymentId"), execution.getVariable("amountMinor"));
        }
    }

    /** Compensation handler of "Book payout": a reversing entry, the booking itself stays (an audit trail). */
    @Component("reverseBooking")
    public static class ReverseBooking implements JavaDelegate {
        private final JdbcTemplate jdbc;

        public ReverseBooking(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public void execute(DelegateExecution execution) {
            jdbc.update("INSERT INTO ledger_entry (claim_number, payment_id, kind, amount_minor) VALUES (?, ?, 'REVERSAL', ?)",
                    execution.getBusinessKey(), execution.getVariable("paymentId"),
                    -((Number) execution.getVariable("amountMinor")).longValue());
            log.info("Payout {}: booking reversed", execution.getBusinessKey());
        }
    }

    /**
     * Runs after a transaction boundary (asyncBefore): a technical failure is retried by the job executor and then
     * becomes an incident in Cockpit; a rejection by the bank is a business outcome — a BPMN error.
     */
    @Component("executeTransfer")
    public static class ExecuteTransfer implements JavaDelegate {
        private final FakeBank bank;

        public ExecuteTransfer(FakeBank bank) {
            this.bank = bank;
        }

        @Override
        public void execute(DelegateExecution execution) {
            try {
                String transferId = bank.transfer((String) execution.getVariable("bankAccount"),
                        ((Number) execution.getVariable("amountMinor")).longValue(),
                        (String) execution.getVariable("paymentId"));
                execution.setVariable("transferId", transferId);
            } catch (FakeBank.TransferRejectedException e) {
                throw new BpmnError("TRANSFER_REJECTED", e.getMessage());
            }
        }
    }
}
