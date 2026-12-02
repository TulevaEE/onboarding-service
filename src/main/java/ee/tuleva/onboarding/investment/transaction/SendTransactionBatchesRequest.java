package ee.tuleva.onboarding.investment.transaction;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record SendTransactionBatchesRequest(
    @NotEmpty List<@Valid @NotNull ReviewedBatch> batches,
    @Nullable @Pattern(regexp = "[0-9a-f]{64}") String confirmedFingerprint) {}
