package ee.tuleva.onboarding.investment.transaction;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record MarkTechnicalBreachRequest(
    @NotNull PreTradeFindingKind kind,
    @Nullable @Pattern(regexp = "[A-Z]{2}[A-Z0-9]{9}[0-9]") String isin,
    @NotBlank @Size(max = 500) String reason) {}
