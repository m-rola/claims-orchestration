package it.rolaconsulting.claims.fnol;

import org.springframework.context.annotation.Import;
import it.rolaconsulting.claims.TestInfrastructure;
import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.process.test.api.assertions.ProcessInstanceSelectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** First notice of loss through the REST API, down to the process instance it starts. */
@SpringBootTest(properties = "claims.documents.directory=target/test-documents")
@AutoConfigureMockMvc
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
class FnolApiTest {

    @Autowired
    private MockMvcTester mvc;

    @Test
    void reportedClaimGetsNumberAndStartsProcess() throws Exception {
        MvcTestResult result = mvc.post().uri("/api/claims")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "policyNumber": "POL-100-200",
                          "incidentDate": "2026-11-20",
                          "damageType": "GLASS",
                          "description": "Windscreen cracked by a stone on the motorway",
                          "estimatedAmount": 1450.00
                        }
                        """)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        String body = result.getResponse().getContentAsString();
        String claimNumber = JsonPath.read(body, "$.claimNumber");
        long processInstanceKey = ((Number) JsonPath.read(body, "$.processInstanceKey")).longValue();

        assertThat(claimNumber).matches("CLM-\\d{4}-\\d{8}");
        assertThat(result).headers().hasValue("Location", "/api/claims/" + claimNumber);
        // JSON only, no estimate: the AI review flags MISSING_ESTIMATE and an adjuster takes over
        assertThatProcessInstance(ProcessInstanceSelectors.byKey(processInstanceKey))
                .isActive()
                .hasActiveElements("assess-claim")
                .hasVariable("claimNumber", claimNumber)
                .hasVariable("estimatedAmountMinor", 145_000);
    }

    @Test
    void reportWithEstimateStoresDocumentAndAiReviewsIt() throws Exception {
        byte[] estimate = java.nio.file.Files.readAllBytes(java.nio.file.Path.of("../samples/estimates/estimate-glass.pdf"));
        MvcTestResult result = mvc.post().uri("/api/claims")
                .multipart()
                .file(new org.springframework.mock.web.MockMultipartFile("estimate", "estimate-glass.pdf",
                        "application/pdf", estimate))
                .file(new org.springframework.mock.web.MockMultipartFile("claim", "", "application/json", """
                        {
                          "policyNumber": "POL-100-200",
                          "incidentDate": "2026-11-20",
                          "damageType": "GLASS",
                          "description": "Windscreen cracked by a stone on the motorway",
                          "estimatedAmount": 1450.00
                        }
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        long processInstanceKey = ((Number) JsonPath.read(result.getResponse().getContentAsString(),
                "$.processInstanceKey")).longValue();
        assertThatProcessInstance(ProcessInstanceSelectors.byKey(processInstanceKey))
                .hasCompletedElements("calculate-settlement")
                .hasActiveElements("wait-for-payment")
                .hasVariableSatisfies("estimateDocument", java.util.Map.class, document -> assertThat(document)
                        .containsEntry("filename", "estimate-glass.pdf")
                        .containsEntry("contentType", "application/pdf"));
    }

    @Test
    void estimateOfUnsupportedTypeIsRejected() {
        MvcTestResult result = mvc.post().uri("/api/claims")
                .multipart()
                .file(new org.springframework.mock.web.MockMultipartFile("estimate", "estimate.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[] {1, 2, 3}))
                .file(new org.springframework.mock.web.MockMultipartFile("claim", "", "application/json", """
                        {"policyNumber": "POL-100-200", "incidentDate": "2026-11-20", "damageType": "GLASS",
                         "description": "Windscreen", "estimatedAmount": 1450.00}
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .exchange();

        assertThat(result).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void invalidReportIsRejectedWithProblemDetails() {
        MvcTestResult result = mvc.post().uri("/api/claims")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "policyNumber": "100-200",
                          "incidentDate": "2999-01-01",
                          "damageType": "GLASS",
                          "description": "",
                          "estimatedAmount": -5
                        }
                        """)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void unknownDamageTypeIsRejected() {
        MvcTestResult result = mvc.post().uri("/api/claims")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "policyNumber": "POL-100-200",
                          "incidentDate": "2026-11-20",
                          "damageType": "ALIENS",
                          "description": "Abducted",
                          "estimatedAmount": 100
                        }
                        """)
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    }
}
