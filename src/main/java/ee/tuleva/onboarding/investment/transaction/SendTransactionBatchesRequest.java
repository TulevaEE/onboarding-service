package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record SendTransactionBatchesRequest(
    @NotEmpty List<@Valid @NotNull ReviewedBatch> batches,
    @Nullable @Pattern(regexp = "[0-9a-f]{64}") String confirmedFingerprint,
    @Nullable @Min(1) Integer packageNumber,
    @Nullable Map<@NotNull OrderEmail, @NotBlank String> emailTexts,
    @Nullable @Valid DashboardConfirmations confirmations) {

  boolean carriesWhatOnlyTheDashboardSends() {
    return packageNumber != null || emailTexts != null || confirmations != null;
  }
}
