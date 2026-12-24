package ee.tuleva.onboarding.taxwin.income;

import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.taxwin.DeclaredMonth;
import ee.tuleva.onboarding.taxwin.IncomeWindow;
import ee.tuleva.onboarding.taxwin.TaxCertificateClient;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@Profile("mock")
class MockTaxCertificateClient implements TaxCertificateClient {

  private static final DeclaredMonth DECLARED_MONTH =
      new DeclaredMonth(new BigDecimal("2500.00"), new BigDecimal("90.00"));

  @Override
  public Map<YearMonth, DeclaredMonth> declaredIncome(
      String personalCode, String consentReference, IncomeWindow window) {
    log.info("Mock declared income lookup");
    return Stream.iterate(window.first(), window::contains, month -> month.plusMonths(1))
        .collect(toMap(month -> month, month -> DECLARED_MONTH));
  }
}
