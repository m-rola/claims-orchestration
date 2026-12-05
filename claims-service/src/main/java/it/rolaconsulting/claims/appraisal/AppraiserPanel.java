package it.rolaconsulting.claims.appraisal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The panel of appraisal offices (fictional, in place of the insurer's partner register).
 *
 * <p>Choice is deterministic: it starts at a position given by the claim number and skips the offices that
 * already failed to deliver — so a retried job picks the same office.
 */
@Component
public class AppraiserPanel {

    private static final List<Appraiser> PANEL = List.of(
            new Appraiser("APR-01", "Biuro Wycen Północ (fictional)", "wyceny.polnoc@example.com"),
            new Appraiser("APR-02", "Biuro Wycen Centrum (fictional)", "wyceny.centrum@example.com"),
            new Appraiser("APR-03", "Biuro Wycen Południe (fictional)", "wyceny.poludnie@example.com"));

    public Optional<Appraiser> choose(String claimNumber, Collection<String> excluded) {
        int start = Math.floorMod(claimNumber.hashCode(), PANEL.size());
        for (int i = 0; i < PANEL.size(); i++) {
            Appraiser candidate = PANEL.get((start + i) % PANEL.size());
            if (!excluded.contains(candidate.id())) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }
}
