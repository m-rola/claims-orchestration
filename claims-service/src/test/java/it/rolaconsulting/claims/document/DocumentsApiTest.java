package it.rolaconsulting.claims.document;

import org.springframework.context.annotation.Import;
import it.rolaconsulting.claims.TestInfrastructure;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.process.test.api.CamundaSpringProcessTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Sending documents later and downloading them. The happy path through the process is in the process tests. */
@SpringBootTest(properties = "claims.documents.directory=target/test-documents")
@AutoConfigureMockMvc
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
class DocumentsApiTest {

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private DocumentStore documents;

    @Test
    void documentForClaimThatIsNotWaitingIsRejected() {
        MvcTestResult result = mvc.post().uri("/api/claims/CLM-2026-99999999/documents")
                .multipart()
                .file(new MockMultipartFile("document", "photo.png", "image/png", new byte[] {1, 2, 3}))
                .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
    }

    @Test
    void storedDocumentCanBeDownloaded() {
        StoredDocument document = documents.save("estimate.pdf", "application/pdf",
                "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8));

        MvcTestResult result = mvc.get().uri("/api/documents/" + document.id()).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).contentType().isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(result).body().asString().isEqualTo("%PDF-1.4 test");
    }

    @Test
    void unknownDocumentIsNotFound() {
        assertThat(mvc.get().uri("/api/documents/not-a-uuid").exchange()).hasStatus(HttpStatus.NOT_FOUND);
    }
}
