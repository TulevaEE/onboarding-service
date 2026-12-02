package ee.tuleva.onboarding.investment.check.health;

import ee.tuleva.onboarding.investment.report.ReportProvider;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class HealthCheckAlertOutbox {

  private final HealthCheckAlertRepository alertRepository;
  private final Clock clock;

  void raise(ReportProvider provider, LocalDate reportDate, String message) {
    alertRepository.recordNotPosted(provider, reportDate, message, clock.instant());
  }
}
