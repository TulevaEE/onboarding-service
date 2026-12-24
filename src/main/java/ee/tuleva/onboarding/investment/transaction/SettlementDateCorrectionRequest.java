package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CorrectionReason.AT_LEAST_THREE_NON_BLANK_CHARACTERS;
import static ee.tuleva.onboarding.investment.transaction.CorrectionReason.LONGEST_REASON;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record SettlementDateCorrectionRequest(
    @Nullable LocalDate from,
    @NotNull LocalDate to,
    @NotNull @Size(max = LONGEST_REASON) @Pattern(regexp = AT_LEAST_THREE_NON_BLANK_CHARACTERS)
        String reason,
    @NotNull @Valid CorrectionApproval approval) {}
