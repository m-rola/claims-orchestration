package it.rolaconsulting.claims.fnol;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * First notice of loss: what the policyholder reports.
 *
 * <p>{@code estimatedAmount} is the repair cost the policyholder declares, in PLN. The AI review reads the
 * total from the attached estimate and the process compares the two.
 */
public record FirstNoticeOfLoss(
        @NotBlank @Pattern(regexp = "POL-\\d{3}-\\d{3}", message = "must look like POL-123-456")
        String policyNumber,

        @NotNull @PastOrPresent
        LocalDate incidentDate,

        @NotNull
        DamageType damageType,

        @NotBlank @Size(max = 2000)
        String description,

        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 9, fraction = 2)
        BigDecimal estimatedAmount,

        // payee account (IBAN) as the policyholder typed it; optional — the payment process validates it
        // and asks for it when it is missing or wrong
        @Size(max = 42)
        String bankAccount) {
}
