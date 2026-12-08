package it.rolaconsulting.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.client.api.response.ActivatedJob;
import it.rolaconsulting.payment.bank.FakeBank;
import it.rolaconsulting.payment.demo.FaultSwitch;
import it.rolaconsulting.payment.process.PaymentWorkers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Jobs are delivered at least once, and a step can run again as a new job. Either way one payment attempt
 * books once and transfers once: the writes are keyed by payment id and attempt, not by the job key.
 */
class IdempotentWorkersTest extends PaymentTestSupport {

    // the fake bank lives for the whole Spring context: each test pays its own payout
    private static final String PAYMENT = "PAY-2026-00000101";
    private static final String PAYMENT_RUN_AGAIN = "PAY-2026-00000102";
    private static final String PAYMENT_NEW_ATTEMPT = "PAY-2026-00000103";
    private static final String PAYMENT_CRASHED = "PAY-2026-00000104";

    @Autowired
    PaymentWorkers workers;
    @Autowired
    FakeBank bank;
    @Autowired
    FaultSwitch faults;

    @Test
    void aRetriedJobBooksAndTransfersOnce() {
        ActivatedJob job = job(4242L);

        workers.bookPayout(job, CLAIM, PAYMENT, null, 450_000L);
        workers.bookPayout(job, CLAIM, PAYMENT, null, 450_000L);
        int transfersBefore = bank.transfersMade();
        var first = workers.executeTransfer(PAYMENT, null, VALID_IBAN, 450_000L);
        var second = workers.executeTransfer(PAYMENT, null, VALID_IBAN, 450_000L);

        assertThat(ledger()).containsExactly("BOOKING 450000");
        assertThat(second).isEqualTo(first);
        assertThat(bank.transfersMade()).isEqualTo(transfersBefore + 1);
    }

    /** An operator moves the token back in Operate after the money went out: same attempt, new job key. */
    @Test
    void theSameStepRunAgainAsANewJobBooksAndTransfersOnce() {
        workers.bookPayout(job(5001L), CLAIM, PAYMENT_RUN_AGAIN, 1, 450_000L);
        int transfersBefore = bank.transfersMade();
        var first = workers.executeTransfer(PAYMENT_RUN_AGAIN, 1, VALID_IBAN, 450_000L);

        workers.bookPayout(job(5002L), CLAIM, PAYMENT_RUN_AGAIN, 1, 450_000L);
        var again = workers.executeTransfer(PAYMENT_RUN_AGAIN, 1, VALID_IBAN, 450_000L);

        assertThat(ledger()).containsExactly("BOOKING 450000");
        assertThat(again).isEqualTo(first);
        assertThat(bank.transfersMade()).isEqualTo(transfersBefore + 1);
    }

    /** New bank details after a rejection are a new attempt: its own booking and its own transfer. */
    @Test
    void aNewAttemptBooksAndTransfersAgain() {
        workers.bookPayout(job(6001L), CLAIM, PAYMENT_NEW_ATTEMPT, 1, 450_000L);
        workers.reverseBooking(job(6002L), CLAIM, PAYMENT_NEW_ATTEMPT, 1, 450_000L);
        workers.bookPayout(job(6003L), CLAIM, PAYMENT_NEW_ATTEMPT, 2, 450_000L);
        var transfer = workers.executeTransfer(PAYMENT_NEW_ATTEMPT, 2, VALID_IBAN, 450_000L);

        assertThat(ledger()).containsExactly("BOOKING 450000", "REVERSAL -450000", "BOOKING 450000");
        assertThat(transfer).containsEntry("transferId", "TRF-" + PAYMENT_NEW_ATTEMPT + "-2");
    }

    /** The worker dies after the bank said yes: the job comes again, the bank sees the same reference, one transfer. */
    @Test
    void aWorkerThatCrashedAfterTheBankCallTransfersOnce() {
        workers.bookPayout(job(7001L), CLAIM, PAYMENT_CRASHED, 1, 450_000L);
        int transfersBefore = bank.transfersMade();
        faults.armCrashAfterTransfer();

        assertThatThrownBy(() -> workers.executeTransfer(PAYMENT_CRASHED, 1, VALID_IBAN, 450_000L))
                .isInstanceOf(FaultSwitch.InjectedFault.class);
        var redelivered = workers.executeTransfer(PAYMENT_CRASHED, 1, VALID_IBAN, 450_000L);

        assertThat(redelivered).containsEntry("transferId", "TRF-" + PAYMENT_CRASHED + "-1");
        assertThat(bank.transfersMade()).isEqualTo(transfersBefore + 1);
        assertThat(bank.requests()).filteredOn(r -> r.reference().equals(PAYMENT_CRASHED + "-1"))
                .extracting(FakeBank.Request::outcome).containsExactly("TRANSFERRED", "ALREADY_TRANSFERRED");
        assertThat(ledger()).containsExactly("BOOKING 450000");
    }

    private static ActivatedJob job(long key) {
        ActivatedJob job = mock(ActivatedJob.class);
        when(job.getKey()).thenReturn(key);
        return job;
    }
}
