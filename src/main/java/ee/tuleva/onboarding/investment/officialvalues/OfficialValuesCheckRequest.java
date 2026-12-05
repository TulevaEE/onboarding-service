package ee.tuleva.onboarding.investment.officialvalues;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record OfficialValuesCheckRequest(
    @NotBlank String document,
    @NotBlank String commit,
    @NotBlank String version,
    @NotNull LocalDate effectiveFrom,
    @Nullable String pr,
    @Nullable String protokoll,
    @NotNull OfficialValueKind kind,
    @NotNull List<Map<String, String>> rows) {}
