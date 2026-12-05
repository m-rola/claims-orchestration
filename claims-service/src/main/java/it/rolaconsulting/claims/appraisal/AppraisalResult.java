package it.rolaconsulting.claims.appraisal;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** What the appraiser reports with the PDF: repair cost in PLN, total loss or not, remarks. */
public record AppraisalResult(@NotNull @PositiveOrZero BigDecimal assessedCost,
                              boolean totalLoss,
                              @Size(max = 2000) String comment) {
}
