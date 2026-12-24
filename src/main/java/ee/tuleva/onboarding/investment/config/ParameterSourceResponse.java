package ee.tuleva.onboarding.investment.config;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record ParameterSourceResponse(
    long sourceChangeId,
    String parameter,
    ParameterSourceType previousSourceType,
    ParameterSourceType sourceType,
    String document,
    @Nullable String point,
    Instant recordedAt) {}
