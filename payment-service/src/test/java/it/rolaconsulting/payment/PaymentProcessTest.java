package it.rolaconsulting.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.assertThat;
import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.complete;
import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.execute;
import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.job;
import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.task;
import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.withVariables;

import it.rolaconsulting.payment.bank.FakeBank;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.Test;

class PaymentProcessTest extends PaymentTestSupport {

    private static final long SMALL = 450_000L;      // 4,500 PLN: no approval
    private static final long LARGE = 3_500_000L;    // 35,000 PLN: treasury approves

    @Test
    void paysASmallClaimStraightThrough() {
        String claim = newClaimNumber();
        ProcessInstance payout = startPayout(claim, SMALL, VALID_IBAN);

        // execute-transfer is asyncBefore: the booking committed, the transfer waits for the job executor
        assertThat(payout).isWaitingAt("execute-transfer").variables()
                .containsEntry("paymentId", "PAY-" + claim.substring(4))
                .containsEntry("accountValid", true);
        assertThat(ledger(claim)).containsExactly("BOOKING 450000");

        execute(job());

        assertThat(payout).hasPassed("publish-payment-completed").isEnded().hasPassed("payout-done");
        assertThat(payout).variables().containsKey("transferId");
        assertThat(outboxEvents(claim)).containsExactly("PaymentCompleted");
    }

    @Test
    void asksForBankDetailsWhenTheAccountIsMissingOrInvalid() {
        String claim = newClaimNumber();
        ProcessInstance payout = startPayout(claim, SMALL, null);

        assertThat(payout).isWaitingAt("collect-bank-details");
        assertThat(task()).hasCandidateGroup("treasury");

        complete(task(), withVariables("bankAccount", "PL00109010140000000123456789"));   // wrong check digits
        assertThat(payout).isWaitingAt("collect-bank-details");

        complete(task(), withVariables("bankAccount", "pl48 1090 1014 0000 0001 2345 6789"));
        assertThat(payout).isWaitingAt("execute-transfer").variables().containsEntry("bankAccount", VALID_IBAN);
    }

    @Test
    void treasuryApprovesALargePayout() {
        String claim = newClaimNumber();
        ProcessInstance payout = startPayout(claim, LARGE, VALID_IBAN);

        assertThat(payout).isWaitingAt("approve-payout");
        assertThat(ledger(claim)).isEmpty();

        complete(task(), withVariables("approved", true, "approvalComment", "Checked against the appraisal"));
        execute(job());

        assertThat(payout).isEnded().hasPassed("book-payout", "payout-done");
        assertThat(outboxEvents(claim)).containsExactly("PaymentCompleted");
    }

    @Test
    void aRejectedApprovalCancelsThePayout() {
        String claim = newClaimNumber();
        ProcessInstance payout = startPayout(claim, LARGE, VALID_IBAN);
        assertThat(payout).isWaitingAt("approve-payout");

        complete(task(), withVariables("approved", false, "approvalComment", "Amount disputed by the customer"));

        assertThat(payout).isEnded().hasPassed("payout-cancelled").hasNotPassed("book-payout");
        assertThat(ledger(claim)).isEmpty();
        assertThat(outboxEvents(claim)).containsExactly("PaymentCancelled");
        String reason = jdbc.queryForObject(
                "SELECT payload->'data'->>'reason' FROM payment_outbox WHERE claim_number = ?", String.class, claim);
        assertThat(reason).isEqualTo("Amount disputed by the customer");
    }

    @Test
    void remindsTreasuryWhileTheApprovalWaits() {
        String claim = newClaimNumber();
        ProcessInstance payout = startPayout(claim, LARGE, VALID_IBAN);
        assertThat(payout).isWaitingAt("approve-payout");

        execute(job("approval-overdue"));
        execute(job("approval-overdue"));   // a cycle: every 48 hours, the task stays open

        assertThat(payout).isWaitingAt("approve-payout").variables().containsEntry("approvalRemindersSent", 2);
    }

    @Test
    void aBankRejectionReversesTheBookingAndAsksForAnotherAccount() {
        String claim = newClaimNumber();
        ProcessInstance payout = startPayout(claim, LARGE, FakeBank.CLOSED_ACCOUNT);
        assertThat(payout).isWaitingAt("approve-payout");
        complete(task(), withVariables("approved", true));

        execute(job());   // the bank rejects the transfer: BPMN error, compensation of "Book payout"

        assertThat(payout).hasPassed("transfer-rejected", "compensate-booking", "reverse-booking")
                .isWaitingAt("collect-bank-details")
                .variables().containsEntry("transferRejection", "Account PL** **** 0000 is closed");
        assertThat(ledger(claim)).containsExactly("BOOKING 3500000", "REVERSAL -3500000");

        complete(task(), withVariables("bankAccount", OTHER_VALID_IBAN));
        // already approved: the corrected account goes straight to booking
        assertThat(payout).isWaitingAt("execute-transfer");
        execute(job());

        assertThat(payout).isEnded().hasPassed("payout-done");
        assertThat(ledger(claim)).containsExactly("BOOKING 3500000", "REVERSAL -3500000", "BOOKING 3500000");
        assertThat(outboxEvents(claim)).containsExactly("PaymentCompleted");
    }
}
