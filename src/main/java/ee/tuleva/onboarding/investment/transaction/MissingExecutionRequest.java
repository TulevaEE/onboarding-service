package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CorrectionReason.AT_LEAST_THREE_NON_BLANK_CHARACTERS;
import static ee.tuleva.onboarding.investment.transaction.CorrectionReason.LONGEST_REASON;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record MissingExecutionRequest(
    @NotNull @Positive BigDecimal quantity,
    @NotNull @Positive BigDecimal unitPrice,
    @NotNull LocalDate tradeDate,
    @NotNull LocalDate settlementDate,
    @Nullable @Size(max = 64) @Pattern(regexp = "\\S+") String brokerReference,
    @NotNull @Size(max = LONGEST_REASON) @Pattern(regexp = AT_LEAST_THREE_NON_BLANK_CHARACTERS)
        String reason,
    @NotNull @Valid CorrectionApproval approval) {}
