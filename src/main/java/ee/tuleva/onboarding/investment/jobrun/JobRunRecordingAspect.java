package ee.tuleva.onboarding.investment.jobrun;

import static org.springframework.core.Ordered.LOWEST_PRECEDENCE;

import java.lang.reflect.Method;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Aspect
@Component
@Order(JobRunRecordingAspect.INSIDE_THE_SCHEDULER_LOCK_AND_OUTSIDE_THE_JOBS_TRANSACTION)
@RequiredArgsConstructor
class JobRunRecordingAspect {

  static final int INSIDE_THE_SCHEDULER_LOCK_AND_OUTSIDE_THE_JOBS_TRANSACTION =
      LOWEST_PRECEDENCE - 1;

  static final String EVERY_SCHEDULED_INVESTMENT_JOB =
      "@annotation(org.springframework.scheduling.annotation.Scheduled)"
          + " && within(ee.tuleva.onboarding.investment..*)"
          + " && !within(ee.tuleva.onboarding.investment.event.trigger.JobTriggerPoller)";

  private final JobRunRecorder recorder;

  @Around(EVERY_SCHEDULED_INVESTMENT_JOB)
  public @Nullable Object record(ProceedingJoinPoint job) throws Throwable {
    return recorder.recordScheduled(jobName(job), job::proceed);
  }

  private static String jobName(ProceedingJoinPoint job) {
    Method method = ((MethodSignature) job.getSignature()).getMethod();
    SchedulerLock lock = method.getAnnotation(SchedulerLock.class);
    return lock != null
        ? lock.name()
        : method.getDeclaringClass().getSimpleName() + "." + method.getName();
  }
}
