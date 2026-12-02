package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.PASS;

import java.util.stream.Stream;

record HealthCheckTransition(
    HealthCheckResult result,
    HealthCheckType checkType,
    HealthCheckSeverity current,
    HealthCheckSeverity previous) {

  Stream<HealthCheckFinding> activeFindings() {
    return result.findings().stream()
        .filter(finding -> finding.checkType() == checkType && finding.severity() != PASS);
  }
}
