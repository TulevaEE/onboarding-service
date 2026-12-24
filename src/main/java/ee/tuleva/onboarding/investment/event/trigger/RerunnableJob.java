package ee.tuleva.onboarding.investment.event.trigger;

import static java.util.Objects.requireNonNull;

record RerunnableJob(String name, String lockName, Locking locking) {

  enum Locking {
    HELD_BY_THE_RERUN,
    TAKEN_BY_THE_JOB
  }

  Object event() {
    return requireNonNull(
            JobTriggerPoller.EVENTS.get(name),
            "Rerunnable job has no trigger event: jobName=" + name)
        .get();
  }
}
