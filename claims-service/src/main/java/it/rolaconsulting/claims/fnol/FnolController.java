package it.rolaconsulting.claims.fnol;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ProcessInstanceEvent;
import it.rolaconsulting.claims.Money;
import it.rolaconsulting.claims.document.DocumentStore;
import it.rolaconsulting.claims.document.StoredDocument;
import jakarta.validation.Valid;
import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Entry point of the claim: starts one {@code claim-handling} instance per first notice of loss.
 *
 * <p>Two forms: JSON only, or multipart with the repair estimate (PDF, PNG or JPEG) attached. Without an
 * estimate the AI review flags {@code MISSING_ESTIMATE} and an adjuster handles the claim.
 *
 * <p>The claim number is the instance's business id, so Operate finds the instance by the number the
 * customer quotes on the phone.
 */
@RestController
@RequestMapping("/api/claims")
class FnolController {

    static final String PROCESS_ID = "claim-handling";

    private static final Logger log = LoggerFactory.getLogger(FnolController.class);

    private final CamundaClient camunda;
    private final ClaimNumberGenerator claimNumbers;
    private final DocumentStore documents;

    FnolController(CamundaClient camunda, ClaimNumberGenerator claimNumbers, DocumentStore documents) {
        this.camunda = camunda;
        this.claimNumbers = claimNumbers;
        this.documents = documents;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ClaimReported> report(@Valid @RequestBody FirstNoticeOfLoss fnol) {
        return start(fnol, null);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ClaimReported> reportWithEstimate(@Valid @RequestPart("claim") FirstNoticeOfLoss fnol,
                                                     @RequestPart(name = "estimate", required = false)
                                                     MultipartFile estimate) throws IOException {
        StoredDocument document = null;
        if (estimate != null && !estimate.isEmpty()) {
            if (!DocumentStore.ACCEPTED_TYPES.contains(estimate.getContentType())) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                        "The estimate must be a PDF, PNG or JPEG file");
            }
            document = documents.save(estimate.getOriginalFilename(), estimate.getContentType(),
                    estimate.getBytes());
        }
        return start(fnol, document);
    }

    private ResponseEntity<ClaimReported> start(FirstNoticeOfLoss fnol, StoredDocument estimate) {
        String claimNumber = claimNumbers.next();

        Map<String, Object> variables = new HashMap<>();
        variables.put("claimNumber", claimNumber);
        variables.put("policyNumber", fnol.policyNumber());
        variables.put("incidentDate", fnol.incidentDate().toString());
        variables.put("damageType", fnol.damageType().name());
        variables.put("description", fnol.description());
        variables.put("estimatedAmountMinor", Money.toMinor(fnol.estimatedAmount()));
        variables.put("estimateDocument", estimate);   // null when no estimate was attached
        variables.put("bankAccount", fnol.bankAccount());   // checked by the payment process, not here

        ProcessInstanceEvent instance = camunda.newCreateInstanceCommand()
                .bpmnProcessId(PROCESS_ID)
                .latestVersion()
                .businessId(claimNumber)
                .variables(variables)
                .send()
                .join();

        log.info("Claim {} reported for policy {}, estimate {}, process instance {}", claimNumber,
                fnol.policyNumber(), estimate == null ? "missing" : estimate.filename(),
                instance.getProcessInstanceKey());

        return ResponseEntity.created(URI.create("/api/claims/" + claimNumber))
                .body(new ClaimReported(claimNumber, instance.getProcessInstanceKey()));
    }
}
