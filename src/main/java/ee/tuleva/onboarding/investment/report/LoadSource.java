package ee.tuleva.onboarding.investment.report;

import static ee.tuleva.onboarding.investment.report.SourceKind.JOB;
import static ee.tuleva.onboarding.investment.report.SourceKind.UPLOAD;

public record LoadSource(SourceKind kind, String name) {

  public static LoadSource upload(String actor) {
    return new LoadSource(UPLOAD, actor);
  }

  public static LoadSource job(String jobName) {
    return new LoadSource(JOB, jobName);
  }
}
