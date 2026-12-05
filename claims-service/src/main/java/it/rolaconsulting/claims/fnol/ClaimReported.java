package it.rolaconsulting.claims.fnol;

/** Answer to a first notice of loss: the claim number the policyholder quotes from now on. */
public record ClaimReported(String claimNumber, long processInstanceKey) {
}
