package it.rolaconsulting.payment.process;

import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Beans called from JUEL expressions in the BPMN — a common Camunda 7 style, and a migration topic. */
public final class PaymentBeans {

    private PaymentBeans() {
    }

    /** {@code ${paymentPolicy.needsApproval(amountMinor)}} */
    @Component("paymentPolicy")
    public static class PaymentPolicy {
        private final long approvalThresholdMinor;

        public PaymentPolicy(@Value("${payments.approval-threshold-minor}") long approvalThresholdMinor) {
            this.approvalThresholdMinor = approvalThresholdMinor;
        }

        public boolean needsApproval(Object amountMinor) {
            return ((Number) amountMinor).longValue() > approvalThresholdMinor;
        }
    }

    /** {@code ${paymentIds.forClaim(execution.processBusinessKey)}}: one payout per claim. */
    @Component("paymentIds")
    public static class PaymentIds {
        public String forClaim(String claimNumber) {
            return "PAY-" + claimNumber.substring(claimNumber.indexOf('-') + 1);
        }
    }

    /** {@code ${approvalReminder.send(execution)}}: an expression service task, no delegate class. */
    @Component("approvalReminder")
    public static class ApprovalReminder {
        private static final Logger log = LoggerFactory.getLogger(ApprovalReminder.class);

        public void send(DelegateExecution execution) {
            Object sent = execution.getVariable("approvalRemindersSent");
            int count = sent == null ? 1 : ((Number) sent).intValue() + 1;
            execution.setVariable("approvalRemindersSent", count);
            log.info("Payout {}: approval still pending, reminder {} to treasury", execution.getProcessBusinessKey(), count);
        }
    }
}
