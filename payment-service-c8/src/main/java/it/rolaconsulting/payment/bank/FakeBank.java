package it.rolaconsulting.payment.bank;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Stands in for the bank's transfer API. Fictional: one account is "closed", so a transfer to it is rejected.
 *
 * <p>Idempotent by reference, as real transfer APIs are: a job retried after a lost answer must not pay twice.
 * Under Camunda 7 the same risk existed (a transaction rolled back after the call); Camunda 8's at-least-once
 * jobs make it impossible to ignore.
 */
@Component
public class FakeBank {

    public static final String CLOSED_ACCOUNT = "PL02124010000000000000000000";

    private static final Logger log = LoggerFactory.getLogger(FakeBank.class);
    private static final Set<String> CLOSED_ACCOUNTS = Set.of(CLOSED_ACCOUNT);

    private final Map<String, String> transfers = new ConcurrentHashMap<>();

    /** @return the bank's transfer id; the same for the same reference */
    public String transfer(String iban, long amountMinor, String reference) {
        if (CLOSED_ACCOUNTS.contains(Iban.normalize(iban))) {
            throw new TransferRejectedException("Account " + Iban.mask(iban) + " is closed");
        }
        return transfers.computeIfAbsent(reference, ref -> {
            log.info("Transfer TRF-{}: {} grosze to {}", ref, amountMinor, Iban.mask(iban));
            return "TRF-" + ref;
        });
    }

    public int transfersMade() {
        return transfers.size();
    }

    public static class TransferRejectedException extends RuntimeException {
        public TransferRejectedException(String message) {
            super(message);
        }
    }
}
