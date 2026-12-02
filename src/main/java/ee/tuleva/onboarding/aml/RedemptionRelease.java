package ee.tuleva.onboarding.aml;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record RedemptionRelease(
    long releaseId,
    UUID requestId,
    @Nullable Instant heldAt,
    Set<String> reasons,
    String by,
    String reason) {}
