package ee.tuleva.onboarding.investment.event.trigger;

import java.time.Instant;

public record JobRerunResponse(
    long id, String jobName, String status, String requestedBy, Instant requestedAt) {}
