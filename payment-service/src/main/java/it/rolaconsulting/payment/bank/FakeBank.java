package it.rolaconsulting.payment.bank;

import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Stands in for the bank's transfer API. Fictional: one account is "closed", so a transfer to it is rejected —
 * the business failure the payment process compensates.
 */
@Component
public class FakeBank {

    public static final String CLOSED_ACCOUNT = "PL02124010000000000000000000";

    private static final Logger log = LoggerFactory.getLogger(FakeBank.class);
    private static final Set<String> CLOSED_ACCOUNTS = Set.of(CLOSED_ACCOUNT);

    /** @return the bank's transfer reference */
    public String transfer(String iban, long amountMinor, String reference) {
        if (CLOSED_ACCOUNTS.contains(Iban.normalize(iban))) {
            throw new TransferRejectedException("Account " + Iban.mask(iban) + " is closed");
        }
        String transferId = "TRF-" + reference;
        log.info("Transfer {}: {} grosze to {}", transferId, amountMinor, Iban.mask(iban));
        return transferId;
    }

    public static class TransferRejectedException extends RuntimeException {
        public TransferRejectedException(String message) {
            super(message);
        }
    }
}
