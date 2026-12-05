package it.rolaconsulting.claims.appraisal;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.ProblemException;
import it.rolaconsulting.claims.Money;
import it.rolaconsulting.claims.document.DocumentStore;
import it.rolaconsulting.claims.document.StoredDocument;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * The appraiser's report: a PDF and the result. Correlated to the waiting {@code expert-appraisal} instance by
 * claim number; 409 if no appraisal is waiting (none ordered, already delivered, or the deadline passed and the
 * order went to another office).
 */
@RestController
class AppraisalController {

    static final String APPRAISAL_REPORT_RECEIVED = "appraisal-report-received";

    private static final Logger log = LoggerFactory.getLogger(AppraisalController.class);

    private final DocumentStore documents;
    private final CamundaClient camunda;

    AppraisalController(DocumentStore documents, CamundaClient camunda) {
        this.documents = documents;
        this.camunda = camunda;
    }

    @PostMapping(path = "/api/claims/{claimNumber}/appraisal", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<StoredDocument> report(@PathVariable String claimNumber,
                                          @RequestPart("result") @Valid AppraisalResult result,
                                          @RequestPart("report") MultipartFile file) throws IOException {
        if (file.isEmpty() || !"application/pdf".equals(file.getContentType())) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The appraisal report must be a PDF");
        }
        StoredDocument report = documents.save(file.getOriginalFilename(), file.getContentType(), file.getBytes());

        Map<String, Object> appraisalReport = new HashMap<>();
        appraisalReport.put("assessedCostMinor", Money.toMinor(result.assessedCost()));
        appraisalReport.put("totalLoss", result.totalLoss());
        appraisalReport.put("comment", result.comment());
        appraisalReport.put("document", report);
        try {
            camunda.newCorrelateMessageCommand()
                    .messageName(APPRAISAL_REPORT_RECEIVED)
                    .correlationKey(claimNumber)
                    .variables(Map.of("appraisalReport", appraisalReport))
                    .send()
                    .join();
        } catch (ProblemException e) {
            if (e.code() == HttpStatus.NOT_FOUND.value()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "No appraisal is waiting for claim " + claimNumber);
            }
            throw e;
        }
        log.info("Claim {}: appraisal report received, {} PLN", claimNumber, result.assessedCost());
        return ResponseEntity.accepted().body(report);
    }
}
