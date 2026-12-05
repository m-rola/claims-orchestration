package it.rolaconsulting.claims.policy;

import java.util.List;

/**
 * The policy as the process sees it, stored as the {@code policy} process variable.
 *
 * <p>Dates are ISO strings so the DMN tables can use FEEL {@code date(...)} on them directly. Money is in
 * grosze (see ADR 0001). An unknown policy is {@code found = false} with everything else empty: the
 * coverage decision, not the worker, decides what that means for the claim.
 */
public record PolicySnapshot(
        boolean found,
        String validFrom,
        String validTo,
        List<String> coverages,
        Long deductibleMinor) {

    public static PolicySnapshot notFound() {
        return new PolicySnapshot(false, null, null, List.of(), null);
    }
}
