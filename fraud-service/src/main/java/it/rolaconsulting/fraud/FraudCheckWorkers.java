package it.rolaconsulting.fraud;

import io.camunda.client.CamundaClient;
import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import io.camunda.client.api.command.ProblemException;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.worker.JobClient;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Jobs of the fraud-check process. */
@Component
public class FraudCheckWorkers {

    static final String FRAUD_CHECK_COMPLETED = "fraud-check-completed";

    private static final Logger log = LoggerFactory.getLogger(FraudCheckWorkers.class);

    private final CamundaClient camunda;
    private final Duration resultTimeToLive;

    FraudCheckWorkers(CamundaClient camunda, @Value("${fraud.result-time-to-live}") Duration resultTimeToLive) {
        this.camunda = camunda;
        this.resultTimeToLive = resultTimeToLive;
    }

    /**
     * Sends the result to the claim as a <em>published</em> message with a time to live, not a synchronous
     * correlation: if the claim has not opened its subscription yet, the message waits for it. The message id
     * makes a retried job harmless.
     */
    @JobWorker(type = "report-fraud-result")
    public void reportResult(ActivatedJob job, @Variable String claimNumber, @Variable Map<String, Object> fraudCheck) {
        try {
            camunda.newPublishMessageCommand()
                    .messageName(FRAUD_CHECK_COMPLETED)
                    .correlationKey(claimNumber)
                    .messageId("fraud-check-" + job.getProcessInstanceKey())
                    .timeToLive(resultTimeToLive)
                    .variables(Map.of("fraudCheck", fraudCheck))
                    .send()
                    .join();
        } catch (ProblemException e) {
            if (e.code() != 409) {
                throw e;
            }
        }
        log.info("Claim {}: fraud check {} (score {})", claimNumber, fraudCheck.get("result"), fraudCheck.get("score"));
    }

    /** Task listener (completing) on the investigation: someone must own the decision, and it is recorded. */
    @JobWorker(type = "record-investigator", autoComplete = false)
    public void recordInvestigator(JobClient jobs, ActivatedJob job) {
        String assignee = job.getUserTask().getAssignee();
        if (assignee == null || assignee.isBlank()) {
            jobs.newCompleteCommand(job)
                    .withResult(result -> result.forUserTask().deny(true, "Assign the task to yourself before completing it."))
                    .send()
                    .join();
            return;
        }
        camunda.newSetVariablesCommand(job.getProcessInstanceKey())
                .variables(Map.of("investigatedBy", assignee))
                .send()
                .join();
        jobs.newCompleteCommand(job).send().join();
    }
}
