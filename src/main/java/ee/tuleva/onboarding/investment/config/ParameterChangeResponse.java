package ee.tuleva.onboarding.investment.config;

import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record ParameterChangeResponse(
    long changeId,
    String parameter,
    @Nullable String fund,
    @Nullable String isin,
    LocalDate effectiveDate,
    ParameterChangeType change,
    Instant recordedAt) {}
