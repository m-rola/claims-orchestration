package it.rolaconsulting.claims.document;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.ProblemException;
import java.io.IOException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Documents sent later, at the adjuster's request, and download links for the adjuster.
 *
 * <p>Uploading correlates the {@code documents-received} message to the claim synchronously: if the claim
 * is not waiting for documents, the caller gets 409 instead of a message that silently expires.
 */
@RestController
class DocumentsController {

    static final String DOCUMENTS_RECEIVED = "documents-received";

    private static final Logger log = LoggerFactory.getLogger(DocumentsController.class);

    private final DocumentStore documents;
    private final CamundaClient camunda;

    DocumentsController(DocumentStore documents, CamundaClient camunda) {
        this.documents = documents;
        this.camunda = camunda;
    }

    @PostMapping(path = "/api/claims/{claimNumber}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<StoredDocument> send(@PathVariable String claimNumber,
                                        @RequestPart("document") MultipartFile file) throws IOException {
        if (file.isEmpty() || !DocumentStore.ACCEPTED_TYPES.contains(file.getContentType())) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The document must be a PDF, PNG or JPEG file");
        }
        StoredDocument document = documents.save(file.getOriginalFilename(), file.getContentType(), file.getBytes());
        try {
            camunda.newCorrelateMessageCommand()
                    .messageName(DOCUMENTS_RECEIVED)
                    .correlationKey(claimNumber)
                    .variables(Map.of("document", document))
                    .send()
                    .join();
        } catch (ProblemException e) {
            if (e.code() == HttpStatus.NOT_FOUND.value()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Claim " + claimNumber + " is not waiting for documents");
            }
            throw e;
        }
        log.info("Claim {}: document {} received", claimNumber, document.filename());
        return ResponseEntity.accepted().body(document);
    }

    @GetMapping("/api/documents/{id}")
    ResponseEntity<byte[]> download(@PathVariable String id) {
        StoredDocument document = documents.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(document.filename()).build().toString())
                .body(documents.content(id));
    }
}
