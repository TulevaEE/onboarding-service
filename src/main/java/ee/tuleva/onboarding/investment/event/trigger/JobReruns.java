package ee.tuleva.onboarding.investment.event.trigger;

import ee.tuleva.onboarding.investment.jobrun.JobRunRecorder;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class JobReruns {

  private static final String PROCESSING = "PROCESSING";

  private final JobRerunLocks locks;
  private final JobRerunThreads threads;
  private final JobTriggerRepository repository;
  private final JobRunRecorder jobRunRecorder;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  JobRerunResponse start(RerunnableJob job, String reason, JobRerunRequester requester) {
    Runnable release = locks.lock(job);
    try {
      return dispatch(job, repository.save(requested(job, reason, requester)), requester, release);
    } catch (RuntimeException e) {
      release.run();
      throw e;
    }
  }

  private JobRerunResponse dispatch(
      RerunnableJob job, JobTrigger trigger, JobRerunRequester requester, Runnable release) {
    long triggerId = trigger.getId();
    try {
      threads.start(() -> run(job, triggerId, release));
    } catch (RuntimeException e) {
      repository.fail(triggerId, PROCESSING, clock.instant(), e.toString());
      throw e;
    }
    log.info(
        "Job rerun started: jobName={}, triggerId={}, actor={}",
        job.name(),
        triggerId,
        requester.loggedAs());
    return new JobRerunResponse(
        triggerId, job.name(), PROCESSING, requester.recordedAs(), trigger.getCreatedAt());
  }

  private JobTrigger requested(RerunnableJob job, String reason, JobRerunRequester requester) {
    Instant now = clock.instant();
    return JobTrigger.builder()
        .jobName(job.name())
        .status(PROCESSING)
        .createdAt(now)
        .startedAt(now)
        .reason(reason)
        .requestedBy(requester.recordedAs())
        .operatorStatementId(requester.operatorStatementId())
        .build();
  }

  private void run(RerunnableJob job, long triggerId, Runnable release) {
    try {
      jobRunRecorder.recordTriggered(
          job.name(), triggerId, () -> eventPublisher.publishEvent(job.event()));
      repository.complete(triggerId, clock.instant());
    } catch (RuntimeException e) {
      repository.fail(triggerId, PROCESSING, clock.instant(), e.toString());
      log.error("Job rerun failed: jobName={}, triggerId={}", job.name(), triggerId, e);
    } finally {
      release.run();
    }
  }
}
