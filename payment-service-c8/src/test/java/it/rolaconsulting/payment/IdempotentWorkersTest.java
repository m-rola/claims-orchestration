package it.rolaconsulting.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.camunda.client.api.response.ActivatedJob;
import it.rolaconsulting.payment.bank.FakeBank;
import it.rolaconsulting.payment.process.PaymentWorkers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Jobs are delivered at least once: the same job twice must book once and transfer once. */
class IdempotentWorkersTest extends PaymentTestSupport {

    @Autowired
    PaymentWorkers workers;
    @Autowired
    FakeBank bank;

    @Test
    void aRetriedJobBooksAndTransfersOnce() {
        ActivatedJob job = mock(ActivatedJob.class);
        when(job.getKey()).thenReturn(4242L);

        workers.bookPayout(job, CLAIM, "PAY-2026-00000001", 450_000L);
        workers.bookPayout(job, CLAIM, "PAY-2026-00000001", 450_000L);
        int transfersBefore = bank.transfersMade();
        var first = workers.executeTransfer(job, "PAY-2026-00000001", VALID_IBAN, 450_000L);
        var second = workers.executeTransfer(job, "PAY-2026-00000001", VALID_IBAN, 450_000L);

        assertThat(ledger()).containsExactly("BOOKING 450000");
        assertThat(second).isEqualTo(first);
        assertThat(bank.transfersMade()).isEqualTo(transfersBefore + 1);
    }
}
