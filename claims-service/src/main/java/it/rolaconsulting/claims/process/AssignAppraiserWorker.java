package it.rolaconsulting.claims.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import it.rolaconsulting.claims.appraisal.Appraiser;
import it.rolaconsulting.claims.appraisal.AppraiserPanel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Orders an appraisal from an office on the panel, skipping offices that already missed their deadline.
 * The order itself reaches the office as the {@code AppraisalOrdered} domain event.
 */
@Component
public class AssignAppraiserWorker {

    private static final Logger log = LoggerFactory.getLogger(AssignAppraiserWorker.class);

    private final AppraiserPanel panel;

    AssignAppraiserWorker(AppraiserPanel panel) {
        this.panel = panel;
    }

    @JobWorker(type = "assign-appraiser")
    public Map<String, Object> assign(@Variable String claimNumber,
                                      @Variable(optional = true) List<String> appraisersTried) {
        List<String> tried = appraisersTried == null ? List.of() : appraisersTried;
        Appraiser appraiser = panel.choose(claimNumber, tried)
                .orElseThrow(() -> new IllegalStateException("No appraiser left on the panel for " + claimNumber));
        List<String> nowTried = new ArrayList<>(tried);
        nowTried.add(appraiser.id());
        log.info("Claim {}: appraisal ordered from {} (attempt {})", claimNumber, appraiser.id(), nowTried.size());
        return Map.of("appraiser", appraiser, "appraisersTried", nowTried);
    }
}
