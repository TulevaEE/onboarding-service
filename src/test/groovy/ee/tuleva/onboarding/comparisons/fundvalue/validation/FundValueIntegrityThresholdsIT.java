package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.FundValueFixture.aFundValue;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.CRITICAL;
import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Discrepancy;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.StaleSource;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  JdbcFundValueRepository.class,
  PublicHolidays.class,
  FundValueIntegrityChecker.class,
  FundValueIntegrityThresholdsIT.SeededParameters.class
})
class FundValueIntegrityThresholdsIT {

  private static final LocalDate TUESDAY = LocalDate.parse("2026-06-09");
  private static final LocalDate PRICE_DATE = LocalDate.parse("2026-11-11");

  private static final InstrumentReference ONE_SOURCE_ETF =
      instrument("ZZ0000000001").displayName("One-source ETF").eodhdTicker("ZZONE.F").build();

  private static final InstrumentReference EURONEXT_ETF =
      instrument("ZZ0000000002").displayName("Euronext ETF").eodhdTicker("ZZPAR.PA.EODHD").build();

  private static final InstrumentReference XETRA_ETF =
      instrument("ZZ0000000003").displayName("Xetra ETF").eodhdTicker("ZZXET.XETRA").build();

  private static final InstrumentReference INDEX_FUND =
      instrument("ZZ0000000004")
          .displayName("Index fund")
          .blackrockProductId("999999")
          .morningstarId("0PZZZZZZZZ")
          .build();

  @Autowired private JdbcFundValueRepository fundValues;
  @Autowired private FundValueIntegrityChecker checker;

  @MockitoBean private PriorityPriceProvider priorityPriceProvider;
  @MockitoBean private InstrumentReferenceService instrumentReferenceService;
  @MockitoBean private OperationsNotificationService notificationService;

  @Test
  void aSourceLastPricedThreeWorkingDaysAgoIsStillFresh() {
    store("ZZONE.F", LocalDate.parse("2026-06-04"), "100.00000");

    assertThat(checker.checkSourceFreshness(ONE_SOURCE_ETF, TUESDAY)).isEmpty();
  }

  @Test
  void aSourceLastPricedFourWorkingDaysAgoIsStale() {
    store("ZZONE.F", LocalDate.parse("2026-06-03"), "100.00000");

    assertThat(checker.checkSourceFreshness(ONE_SOURCE_ETF, TUESDAY))
        .containsExactly(
            new StaleSource(
                "One-source ETF", "EODHD", "ZZONE.F", LocalDate.parse("2026-06-03"), 4));
  }

  @Test
  void fullPrecisionPricesThatDisagreeByExactlyOneThousandthOfAPercentPass() {
    store("ZZ0000000002.XPAR", PRICE_DATE, "100.00000");
    store("ZZPAR.PA.EODHD", PRICE_DATE, "100.00100");

    assertThat(checker.checkCrossProviderIntegrity(EURONEXT_ETF, PRICE_DATE, PRICE_DATE)).isEmpty();
  }

  @Test
  void fullPrecisionPricesThatDisagreeByMoreThanOneThousandthOfAPercentAreCritical() {
    store("ZZ0000000002.XPAR", PRICE_DATE, "100.00000");
    store("ZZPAR.PA.EODHD", PRICE_DATE, "100.00150");

    assertThat(checker.checkCrossProviderIntegrity(EURONEXT_ETF, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("Exchange vs EODHD", CRITICAL));
  }

  @Test
  void pricesPublishedOnlyRoundedThatDisagreeByExactlyATenthOfAPercentPass() {
    store("ZZ0000000004.BLACKROCK", PRICE_DATE, "100.00000");
    store("ZZ0000000004.MORNINGSTAR", PRICE_DATE, "100.10000");

    assertThat(checker.checkCrossProviderIntegrity(INDEX_FUND, PRICE_DATE, PRICE_DATE)).isEmpty();
  }

  @Test
  void pricesPublishedOnlyRoundedThatDisagreeByMoreThanATenthOfAPercentAreCritical() {
    store("ZZ0000000004.BLACKROCK", PRICE_DATE, "100.00000");
    store("ZZ0000000004.MORNINGSTAR", PRICE_DATE, "100.11000");

    assertThat(checker.checkCrossProviderIntegrity(INDEX_FUND, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("BlackRock vs Morningstar", CRITICAL));
  }

  @Test
  void aDeutscheBoerseCloseExactlyHalfAChartUnitFromEodhdPasses() {
    store("ZZXET.XETRA", PRICE_DATE, "4.87450");
    store("ZZ0000000003.XETR", PRICE_DATE, "4.87500");

    assertThat(checker.checkCrossProviderIntegrity(XETRA_ETF, PRICE_DATE, PRICE_DATE)).isEmpty();
  }

  @Test
  void aDeutscheBoerseCloseMoreThanHalfAChartUnitFromEodhdIsCritical() {
    store("ZZXET.XETRA", PRICE_DATE, "4.87440");
    store("ZZ0000000003.XETR", PRICE_DATE, "4.87500");

    assertThat(checker.checkCrossProviderIntegrity(XETRA_ETF, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("EODHD vs Exchange", CRITICAL));
  }

  private void store(String key, LocalDate date, String value) {
    fundValues.save(aFundValue(key, date, new BigDecimal(value)));
  }

  @TestConfiguration
  @ComponentScan(basePackageClasses = InvestmentParameterRepository.class)
  static class SeededParameters {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-11-12T10:00:00Z"), ZoneId.of("Europe/Tallinn"));
    }
  }
}
