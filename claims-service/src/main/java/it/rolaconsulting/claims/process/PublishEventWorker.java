package it.rolaconsulting.claims.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import it.rolaconsulting.claims.events.ClaimEvent;
import it.rolaconsulting.claims.events.Outbox;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Writes the domain event of a process step to the outbox (ADR 0005).
 *
 * <p>Steps of both processes publish here: {@code claim-handling} and {@code expert-appraisal}; element ids are
 * unique across the two. Jobs come from execution listeners on the steps (start of an end event, end of a task) and from the
 * service tasks whose only job is to tell the outside world (request documents, reminder, deadline breach).
 * The BPMN element decides the event; this class decides what the event carries — the event contract lives in
 * code, next to its tests, not in expressions scattered over the model.
 */
@Component
public class PublishEventWorker {

    private static final Logger log = LoggerFactory.getLogger(PublishEventWorker.class);

    private record EventDefinition(String type, Function<Map<String, Object>, Map<String, Object>> data) {
    }

    private static final Map<String, EventDefinition> EVENTS = Map.ofEntries(
            Map.entry("set-deadline", new EventDefinition("ClaimReported", v -> fields(
                    "policyNumber", v.get("policyNumber"),
                    "incidentDate", v.get("incidentDate"),
                    "damageType", v.get("damageType"),
                    "estimatedAmountMinor", v.get("estimatedAmountMinor"),
                    "estimateAttached", v.get("estimateDocument") != null,
                    "statutoryDeadline", v.get("statutoryDeadline")))),
            Map.entry("claim-declined", new EventDefinition("ClaimDeclined", v -> fields(
                    "reason", path(v, "coverage", "declineReason")))),
            Map.entry("determine-route", new EventDefinition("ClaimRouted", v -> fields(
                    "route", v.get("route"),
                    "signals", path(v, "estimateReview", "signals")))),
            Map.entry("request-documents", new EventDefinition("DocumentsRequested", v -> fields(
                    "requestedDocuments", path(v, "assessment", "requestedDocuments"),
                    "statutoryDeadline", v.get("statutoryDeadline")))),
            Map.entry("send-reminder", new EventDefinition("DocumentsReminderSent", v -> fields(
                    "reminderNumber", v.get("remindersSent") instanceof Number n ? n.intValue() + 1 : 1,
                    "requestedDocuments", path(v, "assessment", "requestedDocuments")))),
            Map.entry("wait-for-documents", new EventDefinition("DocumentsReceived", v -> fields(
                    "document", lastReceivedDocument(v)))),
            Map.entry("claim-abandoned", new EventDefinition("ClaimAbandoned", v -> fields(
                    "remindersSent", v.get("remindersSent")))),
            Map.entry("claim-rejected", new EventDefinition("ClaimRejected", v -> fields(
                    "assessedBy", v.get("assessedBy"),
                    "comment", path(v, "assessment", "comment")))),
            Map.entry("review-overdue-claim", new EventDefinition("ClaimEscalated", v -> fields(
                    "statutoryDeadline", v.get("statutoryDeadline")))),
            Map.entry("record-deadline-breach", new EventDefinition("StatutoryDeadlineMissed", v -> fields(
                    "statutoryDeadline", v.get("statutoryDeadline")))),
            Map.entry("assign-appraiser", new EventDefinition("AppraisalOrdered", v -> fields(
                    "appraiserId", path(v, "appraiser", "id"),
                    "appraiserName", path(v, "appraiser", "name"),
                    "attempt", v.get("appraisersTried") instanceof List<?> tried ? tried.size() : 1,
                    "damageType", v.get("damageType"),
                    "estimatedAmountMinor", v.get("estimatedAmountMinor")))),
            Map.entry("wait-for-report", new EventDefinition("AppraisalReportReceived", v -> fields(
                    "appraiserId", path(v, "appraiser", "id"),
                    "assessedCostMinor", path(v, "appraisalReport", "assessedCostMinor"),
                    "totalLoss", path(v, "appraisalReport", "totalLoss")))),
            Map.entry("record-no-appraisal", new EventDefinition("AppraisalNotDelivered", v -> fields(
                    "appraisersTried", v.get("appraisersTried")))),
            Map.entry("request-fraud-check", new EventDefinition("FraudCheckRequested", v -> fields(
                    "policyNumber", v.get("policyNumber"),
                    "policyValidFrom", path(v, "policy", "validFrom"),
                    "incidentDate", v.get("incidentDate"),
                    "damageType", v.get("damageType"),
                    "description", v.get("description"),
                    "estimatedAmountMinor", v.get("estimatedAmountMinor"),
                    "estimateAttached", v.get("estimateDocument") != null,
                    "signals", path(v, "estimateReview", "signals")))),
            Map.entry("wait-for-fraud-result", new EventDefinition("FraudCheckCompleted", v -> fields(
                    "result", path(v, "fraudCheck", "result"),
                    "score", path(v, "fraudCheck", "score"),
                    "reasons", path(v, "fraudCheck", "reasons")))),
            Map.entry("claim-refused-fraud", new EventDefinition("ClaimRefusedForFraud", v -> fields(
                    "reasons", path(v, "fraudCheck", "reasons"),
                    "investigatedBy", path(v, "fraudCheck", "investigatedBy")))),
            Map.entry("claim-paid", new EventDefinition("ClaimPaid", v -> fields(
                    "paymentId", path(v, "payment", "paymentId"),
                    "amountMinor", path(v, "payment", "amountMinor"),
                    "paidAt", path(v, "payment", "paidAt")))),
            Map.entry("claim-payment-cancelled", new EventDefinition("ClaimPaymentCancelled", v -> fields(
                    "reason", path(v, "payment", "reason")))),
            Map.entry("request-payment", new EventDefinition("ClaimSettled", v -> fields(
                    "policyNumber", v.get("policyNumber"),
                    "bankAccount", v.get("bankAccount"),
                    "route", v.get("route"),
                    "amountMinor", path(v, "settlement", "amountMinor"),
                    "costMinor", path(v, "settlement", "costMinor"),
                    "deductibleMinor", path(v, "settlement", "deductibleMinor"),
                    "currency", path(v, "settlement", "currency")))));

    private final Outbox outbox;
    private final Clock clock;

    PublishEventWorker(Outbox outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @JobWorker(type = "publish-event")
    public void publish(ActivatedJob job) {
        EventDefinition definition = EVENTS.get(job.getElementId());
        if (definition == null) {
            // a listener added in the model without an event here: fail loudly (incident), do not drop it
            throw new IllegalStateException("No domain event defined for element " + job.getElementId());
        }
        Map<String, Object> variables = job.getVariablesAsMap();
        var event = new ClaimEvent(Outbox.eventId(job.getKey()), definition.type(),
                (String) variables.get("claimNumber"), clock.instant(), job.getProcessInstanceKey(),
                definition.data().apply(variables));
        if (outbox.append(job.getKey(), event)) {
            log.info("Claim {}: {}", event.claimNumber(), event.eventType());
        }
    }

    static boolean publishes(String elementId) {
        return EVENTS.containsKey(elementId);
    }

    static java.util.Set<String> eventTypes() {
        return EVENTS.values().stream().map(EventDefinition::type).collect(java.util.stream.Collectors.toSet());
    }

    private static Map<String, Object> fields(Object... keysAndValues) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            fields.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return fields;
    }

    private static Object path(Map<String, Object> variables, String variable, String field) {
        return variables.get(variable) instanceof Map<?, ?> map ? map.get(field) : null;
    }

    private static Object lastReceivedDocument(Map<String, Object> variables) {
        if (variables.get("document") != null) {
            return variables.get("document");
        }
        return variables.get("receivedDocuments") instanceof List<?> list && !list.isEmpty() ? list.getLast() : null;
    }
}
