package ee.tuleva.onboarding.investment.jobrun;

import java.time.Instant;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

@Builder
record JobRun(
    String jobName,
    JobRunTriggerSource triggerSource,
    @Nullable Long jobTriggerId,
    Instant startedAt,
    Instant finishedAt,
    JobRunOutcome outcome,
    @Nullable String errorSummary) {}
