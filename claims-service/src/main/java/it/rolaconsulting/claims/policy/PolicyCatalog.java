package it.rolaconsulting.claims.policy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Fictional policies. Stands in for the policy administration system, which a claims process
 * would call over an API.
 */
@Component
public class PolicyCatalog {

    private static final Map<String, PolicySnapshot> POLICIES = Map.of(
            // standard own-damage cover with a 500 PLN deductible
            "POL-100-200", new PolicySnapshot(true, "2026-03-01", "2027-02-28",
                    List.of("COLLISION", "GLASS", "VANDALISM"), 50_000L),
            // full cover, no deductible
            "POL-300-400", new PolicySnapshot(true, "2026-06-01", "2027-05-31",
                    List.of("COLLISION", "GLASS", "THEFT", "VANDALISM", "NATURAL_EVENT"), 0L),
            // started three weeks before the demo incidents: a claim this early is a fraud red flag
            "POL-700-800", new PolicySnapshot(true, "2026-11-01", "2027-10-31",
                    List.of("COLLISION", "GLASS", "THEFT", "VANDALISM", "NATURAL_EVENT"), 50_000L),
            // expired last year
            "POL-500-600", new PolicySnapshot(true, "2025-01-01", "2025-12-31",
                    List.of("COLLISION", "GLASS", "THEFT", "VANDALISM", "NATURAL_EVENT"), 30_000L));

    public Optional<PolicySnapshot> find(String policyNumber) {
        return Optional.ofNullable(POLICIES.get(policyNumber));
    }
}
