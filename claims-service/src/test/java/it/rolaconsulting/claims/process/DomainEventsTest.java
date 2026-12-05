package it.rolaconsulting.claims.process;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.camunda.client.api.response.ProcessInstanceEvent;
import it.rolaconsulting.claims.events.ClaimEvent;
import it.rolaconsulting.claims.events.Outbox;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;
import org.w3c.dom.NodeList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Domain events: from the process step, through the outbox, to the Kafka topic. */
class DomainEventsTest extends ClaimProcessTestSupport {

    @Autowired
    ConsumerFactory<String, String> consumers;

    @Autowired
    Outbox outbox;

    @Autowired
    JsonMapper json;

    @Test
    void fastTrackClaimIsPublishedToKafkaInOrder() throws IOException {
        List<JsonNode> events = new ArrayList<>();
        try (var consumer = consumers.createConsumer("test-" + UUID.randomUUID(), null)) {
            // read only what this test publishes: start at the current end of every partition
            var partitions = consumer.partitionsFor("claims.events").stream()
                    .map(p -> new TopicPartition(p.topic(), p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToEnd(partitions);
            partitions.forEach(consumer::position);

            ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-glass.pdf"));
            assertThatProcessInstance(claim).hasActiveElements("wait-for-payment");   // ClaimSettled is out

            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    JsonNode event = json.readTree(record.value());
                    assertThat(record.key()).isEqualTo("CLM-2026-00000001");
                    assertThat(new String(record.headers().lastHeader("eventType").value()))
                            .isEqualTo(event.get("eventType").asString());
                    events.add(event);
                }
                assertThat(events).hasSize(3);
            });
        }

        assertThat(events).extracting(e -> e.get("eventType").asString())
                .containsExactly("ClaimReported", "ClaimRouted", "ClaimSettled");
        assertThat(events.get(0).get("data").get("estimatedAmountMinor").asLong()).isEqualTo(145_000);
        assertThat(events.get(1).get("data").get("route").asString()).isEqualTo("FAST_TRACK");
        JsonNode settled = events.get(2).get("data");
        assertThat(settled.get("amountMinor").asLong()).isEqualTo(95_000);
        assertThat(settled.get("deductibleMinor").asLong()).isEqualTo(50_000);
        assertThat(settled.get("currency").asString()).isEqualTo("PLN");
    }

    @Test
    void declinedClaimCarriesTheReasonAndIsMarkedPublished() {
        ProcessInstanceEvent claim = reportClaim("POL-500-600", "COLLISION", 300_000, null);
        assertThatProcessInstance(claim).hasCompletedElements("claim-declined");

        assertThat(eventTypes(claim)).containsExactly("ClaimReported", "ClaimDeclined");
        assertThat(jdbc.sql("""
                        SELECT payload->'data'->>'reason' FROM outbox_event
                        WHERE (payload->>'processInstanceKey')::bigint = :key AND event_type = 'ClaimDeclined'
                        """).param("key", claim.getProcessInstanceKey()).query(String.class).single())
                .isEqualTo("POLICY_NOT_ACTIVE");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jdbc.sql("""
                        SELECT count(*) FROM outbox_event
                        WHERE (payload->>'processInstanceKey')::bigint = :key AND published_at IS NULL
                        """).param("key", claim.getProcessInstanceKey()).query(Long.class).single()).isZero());
    }

    @Test
    void adjusterDecisionsAreEvents() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));
        completeAs("anna", awaitTask(claim, "assess-claim"), Map.of("decision", "DECLINE", "comment", "Old damage"));
        assertThatProcessInstance(claim).isCompleted();

        assertThat(eventTypes(claim)).containsExactly("ClaimReported", "ClaimRouted", "ClaimRejected");
    }

    @Test
    void retriedJobDoesNotWriteTheEventTwice() {
        long jobKey = 4_503_599_627_370_496L;
        var event = new ClaimEvent(Outbox.eventId(jobKey), "ClaimReported", "CLM-2026-99999999", Instant.now(),
                1L, Map.of());

        assertThat(outbox.append(jobKey, event)).isTrue();
        assertThat(outbox.append(jobKey, event)).isFalse();
        assertThat(Outbox.eventId(jobKey)).isEqualTo(event.eventId());
    }

    @Test
    void everyStepThatPublishesHasAnEventDefinition() throws Exception {
        List<String> publishing = new ArrayList<>();
        for (String model : List.of("/bpmn/claim-handling.bpmn", "/bpmn/expert-appraisal.bpmn")) {
            try (InputStream bpmn = getClass().getResourceAsStream(model)) {
                var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(bpmn);
                var nodes = (NodeList) XPathFactory.newInstance().newXPath().evaluate(
                        "//*[*[local-name()='extensionElements']//*[@type='publish-event']]/@id",
                        document, XPathConstants.NODESET);
                for (int i = 0; i < nodes.getLength(); i++) {
                    publishing.add(nodes.item(i).getNodeValue());
                }
            }
        }
        assertThat(publishing).hasSize(19).doesNotHaveDuplicates().allMatch(PublishEventWorker::publishes);
    }

    @Test
    void everyEventIsDocumentedInTheContract() throws IOException {
        String contract = java.nio.file.Files.readString(java.nio.file.Path.of("../docs/events.md"));
        // events.md also documents payments.events, published by payment-service: only claims.events here
        contract = contract.substring(0, contract.indexOf("## Payments"));
        var documented = java.util.regex.Pattern.compile("^### `(\\w+)`$", java.util.regex.Pattern.MULTILINE)
                .matcher(contract).results().map(m -> m.group(1)).toList();

        assertThat(documented).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(PublishEventWorker.eventTypes());
    }
}
