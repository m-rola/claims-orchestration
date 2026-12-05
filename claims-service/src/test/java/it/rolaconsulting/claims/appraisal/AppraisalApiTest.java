package it.rolaconsulting.claims.appraisal;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.process.test.api.CamundaSpringProcessTest;
import it.rolaconsulting.claims.TestInfrastructure;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** The appraiser's endpoint. Delivery into a waiting appraisal is covered by ExpertAppraisalProcessTest. */
@SpringBootTest(properties = "claims.documents.directory=target/test-documents")
@AutoConfigureMockMvc
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
class AppraisalApiTest {

    @Autowired
    private MockMvcTester mvc;

    private static MockMultipartFile result(String json) {
        return new MockMultipartFile("result", "", "application/json", json.getBytes());
    }

    private static final MockMultipartFile PDF =
            new MockMultipartFile("report", "appraisal.pdf", "application/pdf", "%PDF-1.4".getBytes());

    @Test
    void reportForClaimWithoutAppraisalIsRejected() {
        assertThat(mvc.post().uri("/api/claims/CLM-2026-99999999/appraisal").multipart()
                .file(result("{\"assessedCost\": 39000, \"totalLoss\": false}")).file(PDF).exchange())
                .hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void reportMustBeAPdf() {
        assertThat(mvc.post().uri("/api/claims/CLM-2026-99999999/appraisal").multipart()
                .file(result("{\"assessedCost\": 39000, \"totalLoss\": false}"))
                .file(new MockMultipartFile("report", "photo.png", "image/png", new byte[] {1}))
                .exchange())
                .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void negativeCostIsInvalid() {
        assertThat(mvc.post().uri("/api/claims/CLM-2026-99999999/appraisal").multipart()
                .file(result("{\"assessedCost\": -1, \"totalLoss\": false}")).file(PDF).exchange())
                .hasStatus(HttpStatus.BAD_REQUEST);
    }
}
