package ee.tuleva.onboarding.investment.transaction;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record FilesToSenderResponse(
    long orderEmailId, String sentTo, String outcome, @Nullable String problem) {}
