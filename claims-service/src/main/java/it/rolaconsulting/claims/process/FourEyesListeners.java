package it.rolaconsulting.claims.process;

import io.camunda.client.CamundaClient;
import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.worker.JobClient;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Four-eyes control enforced by the engine, not by the UI: user task listeners on {@code completing}
 * can deny the completion.
 *
 * <ul>
 *   <li>{@code assess-claim}: must be assigned; the assignee is recorded as {@code assessedBy}.</li>
 *   <li>{@code confirm-assessment}: must be assigned to someone other than {@code assessedBy}.</li>
 * </ul>
 *
 * <p>Task listener jobs cannot return variables, so {@code assessedBy} is set on the process instance with a
 * separate command before the listener job completes.
 */
@Component
public class FourEyesListeners {

    private static final Logger log = LoggerFactory.getLogger(FourEyesListeners.class);

    private final CamundaClient camunda;

    public FourEyesListeners(CamundaClient camunda) {
        this.camunda = camunda;
    }

    @JobWorker(type = "record-assessor", autoComplete = false)
    public void recordAssessor(JobClient jobs, ActivatedJob job) {
        String assignee = job.getUserTask().getAssignee();
        if (assignee == null || assignee.isBlank()) {
            deny(jobs, job, "Assign the task to yourself before completing it.");
            return;
        }
        camunda.newSetVariablesCommand(job.getProcessInstanceKey())
                .variables(Map.of("assessedBy", assignee))
                .send()
                .join();
        jobs.newCompleteCommand(job).send().join();
    }

    @JobWorker(type = "four-eyes-check", autoComplete = false)
    public void fourEyesCheck(JobClient jobs, ActivatedJob job, @Variable String claimNumber,
                              @Variable String assessedBy) {
        String assignee = job.getUserTask().getAssignee();
        if (assignee == null || assignee.isBlank()) {
            deny(jobs, job, "Assign the task to yourself before completing it.");
        } else if (assignee.equals(assessedBy)) {
            log.info("Claim {}: four-eyes denied, {} assessed the claim and cannot confirm it", claimNumber, assignee);
            deny(jobs, job, "Four-eyes: the assessment must be confirmed by someone other than " + assessedBy + ".");
        } else {
            jobs.newCompleteCommand(job).send().join();
        }
    }

    private static void deny(JobClient jobs, ActivatedJob job, String reason) {
        jobs.newCompleteCommand(job)
                .withResult(result -> result.forUserTask().deny(true, reason))
                .send()
                .join();
    }
}
