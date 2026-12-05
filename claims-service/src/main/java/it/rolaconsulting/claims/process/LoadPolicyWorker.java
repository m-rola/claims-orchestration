package it.rolaconsulting.claims.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import it.rolaconsulting.claims.policy.PolicyCatalog;
import it.rolaconsulting.claims.policy.PolicySnapshot;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Loads the policy the claim refers to. A read-only lookup, so retries are harmless.
 *
 * <p>Job worker classes and methods are public: the Camunda client invokes them reflectively and
 * fails with {@code IllegalAccessException} on package-private members.
 */
@Component
public class LoadPolicyWorker {

    private final PolicyCatalog policies;

    public LoadPolicyWorker(PolicyCatalog policies) {
        this.policies = policies;
    }

    @JobWorker(type = "load-policy")
    public Map<String, Object> loadPolicy(@Variable String policyNumber) {
        PolicySnapshot policy = policies.find(policyNumber).orElseGet(PolicySnapshot::notFound);
        return Map.of("policy", policy);
    }
}
