package ee.tuleva.onboarding.aml.sanctions;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AmlServiceVerdictComparison {

  private final MeterRegistry meterRegistry;

  public void compareSanction(
      final SubjectType subjectType, final MatchResponse response, final boolean localHit) {
    compare(subjectType, "SANCTION", response, localHit, AmlServiceVerdict::sanctionHit);
  }

  public void comparePep(
      final SubjectType subjectType, final MatchResponse response, final boolean localHit) {
    compare(subjectType, "PEP", response, localHit, AmlServiceVerdict::pepHit);
  }

  public void countMalformed(final SubjectType subjectType) {
    neverFailing(
        subjectType,
        "VERDICT",
        () -> {
          log.warn(
              "aml-service answered a malformed verdict, comparing none: subjectType={}",
              subjectType);
          meterRegistry
              .counter("aml.screening.verdict.malformed", "subject", subjectType.name())
              .increment();
        });
  }

  private void compare(
      SubjectType subjectType,
      String check,
      MatchResponse response,
      boolean localHit,
      Predicate<AmlServiceVerdict> amlServiceHitOf) {
    AmlServiceVerdict verdict = response.amlServiceVerdict();
    if (verdict == null) {
      return;
    }
    neverFailing(
        subjectType, check, () -> compare(subjectType, check, verdict, localHit, amlServiceHitOf));
  }

  private void compare(
      SubjectType subjectType,
      String check,
      AmlServiceVerdict verdict,
      boolean localHit,
      Predicate<AmlServiceVerdict> amlServiceHitOf) {
    boolean amlServiceHit = amlServiceHitOf.test(verdict);
    if (amlServiceHit == localHit) {
      count("aml.screening.verdict.match", subjectType, check);
      return;
    }
    log.warn(
        "Screening verdict differs from aml-service: subjectType={}, check={}, localHit={},"
            + " amlServiceHit={}, screeningId={}",
        subjectType,
        check,
        localHit,
        amlServiceHit,
        verdict.screeningId());
    count("aml.screening.verdict.mismatch", subjectType, check);
  }

  private void count(String name, SubjectType subjectType, String check) {
    meterRegistry.counter(name, "subject", subjectType.name(), "check", check).increment();
  }

  private static void neverFailing(SubjectType subjectType, String check, Runnable shadowStep) {
    try {
      shadowStep.run();
    } catch (RuntimeException e) {
      log.warn(
          "Screening verdict comparison failed, screening goes on: subjectType={}, check={}",
          subjectType,
          check,
          e);
    }
  }

  public enum SubjectType {
    PERSON,
    COMPANY,
    NAME
  }
}
