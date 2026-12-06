package it.rolaconsulting.payment;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static org.assertj.core.api.Assertions.assertThat;

import it.rolaconsulting.payment.bank.FakeBank;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaymentProcessTest extends PaymentTestSupport {

    private static final long SMALL = 450_000L;      // 4,500 PLN: no approval
    private static final long LARGE = 3_500_000L;    // 35,000 PLN: treasury approves

    @Test
    void paysASmallClaimStraightThrough() {
        var payout = startPayout(SMALL, VALID_IBAN);

        assertThatProcessInstance(payout).isCompleted()
                .hasCompletedElements("validate-account", "book-payout", "execute-transfer", "publish-payment-completed", "payout-done")
                .hasNotActivatedElements("approve-payout", "collect-bank-details")
                .hasVariable("paymentId", "PAY-2026-00000001")
                .hasVariable("transferId", "TRF-PAY-2026-00000001-" + transferJobKey(payout));
        assertThat(ledger()).containsExactly("BOOKING 450000");
        assertThat(outboxEvents()).containsExactly("PaymentCompleted");
    }

    private String transferJobKey(io.camunda.client.api.response.ProcessInstanceEvent payout) {
        return client.newJobSearchRequest()
                .filter(f -> f.processInstanceKey(payout.getProcessInstanceKey()).elementId("execute-transfer"))
                .send().join().items().getFirst().getJobKey().toString();
    }

    @Test
    void asksForBankDetailsWhenTheAccountIsMissingOrInvalid() {
        var payout = startPayout(SMALL, null);

        complete(payout, "collect-bank-details", Map.of("bankAccount", "PL00109010140000000123456789"));
        assertThatProcessInstance(payout).hasActiveElements("collect-bank-details");

        complete(payout, "collect-bank-details", Map.of("bankAccount", "pl48 1090 1014 0000 0001 2345 6789"));
        assertThatProcessInstance(payout).isCompleted().hasVariable("bankAccount", VALID_IBAN);
    }

    @Test
    void treasuryApprovesALargePayout() {
        var payout = startPayout(LARGE, VALID_IBAN);

        assertThatProcessInstance(payout).hasActiveElements("approve-payout");
        assertThat(ledger()).isEmpty();

        complete(payout, "approve-payout", Map.of("approved", true, "approvalComment", "Checked against the appraisal"));

        assertThatProcessInstance(payout).isCompleted().hasCompletedElements("book-payout", "payout-done");
        assertThat(outboxEvents()).containsExactly("PaymentCompleted");
    }

    @Test
    void aRejectedApprovalCancelsThePayout() {
        var payout = startPayout(LARGE, VALID_IBAN);

        complete(payout, "approve-payout", Map.of("approved", false, "approvalComment", "Amount disputed by the customer"));

        assertThatProcessInstance(payout).isCompleted().hasCompletedElements("payout-cancelled")
                .hasNotActivatedElements("book-payout");
        assertThat(ledger()).isEmpty();
        assertThat(outboxEvents()).containsExactly("PaymentCancelled");
        assertThat(jdbc.sql("SELECT payload->'data'->>'reason' FROM payment_outbox WHERE claim_number = :c")
                .param("c", CLAIM).query(String.class).single()).isEqualTo("Amount disputed by the customer");
    }

    @Test
    void remindsTreasuryWhileTheApprovalWaits() {
        var payout = startPayout(LARGE, VALID_IBAN);
        assertThatProcessInstance(payout).hasActiveElements("approve-payout");

        processTest.increaseTime(Duration.ofHours(49));
        assertThatProcessInstance(payout).hasVariable("approvalRemindersSent", 1);
        processTest.increaseTime(Duration.ofHours(49));

        assertThatProcessInstance(payout).hasVariable("approvalRemindersSent", 2).hasActiveElements("approve-payout");
    }

    @Test
    void aBankRejectionReversesTheBookingAndAsksForAnotherAccount() {
        var payout = startPayout(LARGE, FakeBank.CLOSED_ACCOUNT);
        complete(payout, "approve-payout", Map.of("approved", true));

        assertThatProcessInstance(payout)
                .hasCompletedElements("transfer-rejected", "reverse-booking", "compensate-booking")
                .hasActiveElements("collect-bank-details")
                .hasVariable("transferRejection", "Account PL** **** 0000 is closed");
        assertThat(ledger()).containsExactly("BOOKING 3500000", "REVERSAL -3500000");

        complete(payout, "collect-bank-details", Map.of("bankAccount", OTHER_VALID_IBAN));

        // already approved: the corrected account goes straight to booking
        assertThatProcessInstance(payout).isCompleted().hasCompletedElements("payout-done");
        assertThat(ledger()).containsExactly("BOOKING 3500000", "REVERSAL -3500000", "BOOKING 3500000");
        assertThat(outboxEvents()).containsExactly("PaymentCompleted");
    }

    /**
     * What the Data Migrator does: a payout that was waiting in Camunda 7 continues at the same element, with
     * its Camunda 7 variables — here one that was approved there and then rejected by the bank. It must not be
     * approved again, and it keeps its payment id.
     */
    @Test
    void aPayoutMovedFromCamunda7ContinuesWhereItWaited() {
        Map<String, Object> variables = new HashMap<>(variables(LARGE, FakeBank.CLOSED_ACCOUNT));
        variables.put("paymentId", "PAY-2026-00000001");
        variables.put("approved", true);
        variables.put("accountValid", true);
        variables.put("transferRejection", "Account PL** **** 0000 is closed");
        var payout = client.newCreateInstanceCommand().bpmnProcessId("payment").latestVersion()
                .variables(variables).startBeforeElement("collect-bank-details").send().join();

        complete(payout, "collect-bank-details", Map.of("bankAccount", VALID_IBAN));

        assertThatProcessInstance(payout).isCompleted()
                .hasNotActivatedElements("approve-payout", "payout-requested")
                .hasVariable("paymentId", "PAY-2026-00000001");
        assertThat(ledger()).containsExactly("BOOKING 3500000");
    }

    /** Instances the migrator creates carry legacyId: the start event waits for the migrator's job. */
    @Test
    void aMigratedInstanceWaitsForTheDataMigratorAtTheStart() {
        Map<String, Object> variables = new HashMap<>(variables(SMALL, VALID_IBAN));
        variables.put("legacyId", "c7-process-instance-id");
        var payout = client.newCreateInstanceCommand().bpmnProcessId("payment").latestVersion()
                .variables(variables).send().join();

        assertThatProcessInstance(payout).hasActiveElements("payout-requested").hasNotActivatedElements("validate-account");

        processTest.completeJob("migrator");
        assertThatProcessInstance(payout).isCompleted();
    }
}
