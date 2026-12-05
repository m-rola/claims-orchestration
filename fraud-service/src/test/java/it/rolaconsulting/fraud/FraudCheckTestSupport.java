package it.rolaconsulting.fraud;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.process.test.api.CamundaProcessTestContext;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Shared setup. The claim's side is played by {@code fraud-result-probe}: a process that waits for
 * {@code fraud-check-completed} by claim number, exactly as claim-handling does.
 */
@SpringBootTest
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
abstract class FraudCheckTestSupport {

    static final String CLAIM = "CLM-2026-00000042";

    @Autowired
    CamundaClient client;

    @Autowired
    CamundaProcessTestContext processTest;

    @BeforeEach
    void deployProbe() {
        client.newDeployResourceCommand().addResourceFromClasspath("bpmn-test/fraud-result-probe.bpmn").send().join();
    }

    ProcessInstanceEvent claimWaitingForFraudCheck() {
        return client.newCreateInstanceCommand()
                .bpmnProcessId("fraud-result-probe")
                .latestVersion()
                .variables(Map.of("claimNumber", CLAIM))
                .send()
                .join();
    }

    /** The data of a FraudCheckRequested event. */
    static Map<String, Object> request(String damageType, String policyValidFrom, long amountMinor,
                                       boolean estimateAttached, List<String> signals) {
        Map<String, Object> data = new HashMap<>();
        data.put("policyNumber", "POL-300-400");
        data.put("policyValidFrom", policyValidFrom);
        data.put("incidentDate", "2026-11-20");
        data.put("damageType", damageType);
        data.put("description", "Car stolen from a car park");
        data.put("estimatedAmountMinor", amountMinor);
        data.put("estimateAttached", estimateAttached);
        data.put("signals", signals);
        return data;
    }
}
