package it.rolaconsulting.claims.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import it.rolaconsulting.claims.Money;
import it.rolaconsulting.claims.policy.PolicySnapshot;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Settlement = repair cost minus the policy deductible, never below zero. Money in grosze.
 *
 * <p>The repair cost is the adjuster's approved cost when an adjuster assessed the claim, otherwise the
 * declared cost (fast track). A pure calculation from process variables, so it is idempotent.
 */
@Component
public class CalculateSettlementWorker {

    private static final Logger log = LoggerFactory.getLogger(CalculateSettlementWorker.class);

    @JobWorker(type = "calculate-settlement")
    public Map<String, Object> calculateSettlement(@Variable String claimNumber,
                                                   @Variable long estimatedAmountMinor,
                                                   @Variable PolicySnapshot policy,
                                                   @Variable(optional = true) Map<String, Object> assessment) {
        long costMinor = assessment != null && assessment.get("approvedCostMinor") instanceof Number approved
                ? approved.longValue()
                : estimatedAmountMinor;
        long amountMinor = Math.max(0, costMinor - policy.deductibleMinor());
        log.info("Claim {} settled at {} PLN", claimNumber, Money.toPln(amountMinor));
        return Map.of("settlement", Map.of(
                "amountMinor", amountMinor,
                "costMinor", costMinor,
                "deductibleMinor", policy.deductibleMinor(),
                "currency", "PLN"));
    }
}
