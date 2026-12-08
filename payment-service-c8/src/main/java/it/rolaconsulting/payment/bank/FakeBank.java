package it.rolaconsulting.payment.bank;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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

    private static final int REQUESTS_KEPT = 500;

    private final Map<String, String> transfers = new ConcurrentHashMap<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    /** One call of the transfer API, as the bank saw it: the account masked. */
    public record Request(long at, String reference, String account, long amountMinor, String outcome, String transferId) {
    }

    /** @return the bank's transfer id; the same for the same reference */
    public String transfer(String iban, long amountMinor, String reference) {
        if (CLOSED_ACCOUNTS.contains(Iban.normalize(iban))) {
            remember(new Request(System.currentTimeMillis(), reference, Iban.mask(iban), amountMinor, "REJECTED", null));
            throw new TransferRejectedException("Account " + Iban.mask(iban) + " is closed");
        }
        boolean[] isNew = {false};
        String transferId = transfers.computeIfAbsent(reference, ref -> {
            log.info("Transfer TRF-{}: {} grosze to {}", ref, amountMinor, Iban.mask(iban));
            isNew[0] = true;
            return "TRF-" + ref;
        });
        remember(new Request(System.currentTimeMillis(), reference, Iban.mask(iban), amountMinor,
                isNew[0] ? "TRANSFERRED" : "ALREADY_TRANSFERRED", transferId));
        return transferId;
    }

    /** The latest requests, oldest first. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    private void remember(Request request) {
        requests.add(request);
        while (requests.size() > REQUESTS_KEPT) {
            requests.removeFirst();
        }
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
