package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.FundValueFixture.aFundValue;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.CRITICAL;
import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_CROSS_PROVIDER_TOLERANCE_PERCENT;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_ROUNDED_PRICE_TOLERANCE_PERCENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Discrepancy;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.StaleSource;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.config.InvestmentParameter;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  JdbcFundValueRepository.class,
  PriorityPriceProvider.class,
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

  private static final InstrumentReference EURONEXT_ETF_ON_YAHOO =
      instrument("ZZ0000000005")
          .displayName("Euronext ETF on Yahoo")
          .yahooTicker("ZZYAH.PA")
          .eodhdTicker("ZZYAH.PA.EODHD")
          .build();

  private static final String SUSPICIOUS_PRICE_DATA =
      "SUSPICIOUS PRICE DATA — verify instruments/sources before NAV calculation at 11:00\n";

  private static final InstrumentReference INDEX_FUND =
      instrument("ZZ0000000004")
          .displayName("Index fund")
          .blackrockProductId("999999")
          .morningstarId("0PZZZZZZZZ")
          .build();

  @Autowired private JdbcFundValueRepository fundValues;
  @Autowired private FundValueIntegrityChecker checker;
  @Autowired private JdbcClient jdbcClient;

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

  @Test
  void aTwoDecimalDeutscheBoerseCloseHalfACentFromEodhdPasses() {
    store("ZZXET.XETRA", PRICE_DATE, "162.53500");
    store("ZZ0000000003.XETR", PRICE_DATE, "162.54000");

    assertThat(checker.checkCrossProviderIntegrity(XETRA_ETF, PRICE_DATE, PRICE_DATE)).isEmpty();
  }

  @Test
  void aTwoDecimalDeutscheBoerseCloseMoreThanHalfACentFromEodhdIsCritical() {
    store("ZZXET.XETRA", PRICE_DATE, "162.53400");
    store("ZZ0000000003.XETR", PRICE_DATE, "162.54000");

    assertThat(checker.checkCrossProviderIntegrity(XETRA_ETF, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("EODHD vs Exchange", CRITICAL));
  }

  @Test
  void aFourDecimalDeutscheBoerseCloseMoreThanHalfAUnitOfItsFourthDecimalFromEodhdIsCritical() {
    store("ZZXET.XETRA", PRICE_DATE, "4.86600");
    store("ZZ0000000003.XETR", PRICE_DATE, "4.86630");

    assertThat(checker.checkCrossProviderIntegrity(XETRA_ETF, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("EODHD vs Exchange", CRITICAL));
  }

  @Test
  void aRaisedMaxSourceLagKeepsASourceFourWorkingDaysBehindFresh() {
    storeParameter(FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS, TUESDAY, "4");
    store("ZZONE.F", LocalDate.parse("2026-06-03"), "100.00000");

    assertThat(checker.checkSourceFreshness(ONE_SOURCE_ETF, TUESDAY)).isEmpty();
  }

  @Test
  void aTightenedCrossProviderToleranceFlagsFullPrecisionPricesOneThousandthOfAPercentApart() {
    storeParameter(FUND_VALUE_INTEGRITY_CROSS_PROVIDER_TOLERANCE_PERCENT, PRICE_DATE, "0.0005");
    store("ZZ0000000002.XPAR", PRICE_DATE, "100.00000");
    store("ZZPAR.PA.EODHD", PRICE_DATE, "100.00100");

    assertThat(checker.checkCrossProviderIntegrity(EURONEXT_ETF, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("Exchange vs EODHD", CRITICAL));
  }

  @Test
  void aTightenedRoundedPriceToleranceFlagsRoundedPricesATenthOfAPercentApart() {
    storeParameter(FUND_VALUE_INTEGRITY_ROUNDED_PRICE_TOLERANCE_PERCENT, PRICE_DATE, "0.05");
    store("ZZ0000000004.BLACKROCK", PRICE_DATE, "100.00000");
    store("ZZ0000000004.MORNINGSTAR", PRICE_DATE, "100.10000");

    assertThat(checker.checkCrossProviderIntegrity(INDEX_FUND, PRICE_DATE, PRICE_DATE))
        .extracting(Discrepancy::comparisonDescription, Discrepancy::severity)
        .containsExactly(tuple("BlackRock vs Morningstar", CRITICAL));
  }

  @Test
  void anEodhdPriceTheNavNeverUsesStillCountsAsTheSecondSourceOfAParisEtf() {
    given(instrumentReferenceService.activeInstruments()).willReturn(List.of(EURONEXT_ETF));
    store("ZZ0000000002.XPAR", PRICE_DATE, "100.00000", "EURONEXT");
    store("ZZPAR.PA.EODHD", PRICE_DATE, "100.00000", "EODHD");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aParisEtfPricedOnlyByEuronextHasTooFewPriceSources() {
    given(instrumentReferenceService.activeInstruments()).willReturn(List.of(EURONEXT_ETF));
    store("ZZ0000000002.XPAR", PRICE_DATE, "100.00000", "EURONEXT");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService)
        .should()
        .sendMessage(
            SUSPICIOUS_PRICE_DATA + tooFewPriceSources("Euronext ETF ZZ0000000002", "EURONEXT"),
            INVESTMENT);
  }

  @Test
  void aYahooPriceBesideEuronextClearsTooFewPriceSourcesForAParisEtf() {
    given(instrumentReferenceService.activeInstruments())
        .willReturn(List.of(EURONEXT_ETF_ON_YAHOO));
    store("ZZ0000000005.XPAR", PRICE_DATE, "100.00000", "EURONEXT");
    store("ZZYAH.PA", PRICE_DATE, "100.00000", "YAHOO");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aZeroOnlyYahooSeriesIsNotASecondPriceSource() {
    given(instrumentReferenceService.activeInstruments())
        .willReturn(List.of(EURONEXT_ETF_ON_YAHOO));
    store("ZZ0000000005.XPAR", PRICE_DATE, "100.00000", "EURONEXT");
    store("ZZYAH.PA", PRICE_DATE, "0.00000", "YAHOO");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService)
        .should()
        .sendMessage(
            SUSPICIOUS_PRICE_DATA
                + tooFewPriceSources("Euronext ETF on Yahoo ZZ0000000005", "EURONEXT"),
            INVESTMENT);
  }

  @Test
  void aRowAnotherProviderStoredUnderTheYahooKeyIsNotASecondPriceSource() {
    given(instrumentReferenceService.activeInstruments())
        .willReturn(List.of(EURONEXT_ETF_ON_YAHOO));
    store("ZZ0000000005.XPAR", PRICE_DATE, "100.00000", "EURONEXT");
    store("ZZYAH.PA", PRICE_DATE, "100.00000", "PENSIONIKESKUS");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService)
        .should()
        .sendMessage(
            SUSPICIOUS_PRICE_DATA
                + tooFewPriceSources("Euronext ETF on Yahoo ZZ0000000005", "EURONEXT"),
            INVESTMENT);
  }

  @Test
  void aConfiguredSourceThatNeverPricedLeavesAnEtfWithTooFewPriceSources() {
    given(instrumentReferenceService.activeInstruments()).willReturn(List.of(XETRA_ETF));
    store("ZZ0000000003.XETR", PRICE_DATE, "100.00000", "DEUTSCHE_BOERSE");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService)
        .should()
        .sendMessage(
            SUSPICIOUS_PRICE_DATA + tooFewPriceSources("Xetra ETF ZZ0000000003", "DEUTSCHE_BOERSE"),
            INVESTMENT);
  }

  @Test
  void aSourceWhoseLastPriceIsPastTheStaleLimitNoLongerCountsAsAPriceSource() {
    given(instrumentReferenceService.activeInstruments())
        .willReturn(List.of(EURONEXT_ETF_ON_YAHOO));
    store("ZZ0000000005.XPAR", PRICE_DATE, "100.00000", "EURONEXT");
    store("ZZYAH.PA", LocalDate.parse("2026-11-05"), "100.00000", "YAHOO");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService)
        .should()
        .sendMessage(
            SUSPICIOUS_PRICE_DATA
                + tooFewPriceSources("Euronext ETF on Yahoo ZZ0000000005", "EURONEXT")
                + "\n  STALE: Euronext ETF on Yahoo Yahoo last=2026-11-05 (4 working days behind)",
            INVESTMENT);
  }

  @Test
  void aSourceLastPricedThreeWorkingDaysAgoStillCountsAsAPriceSource() {
    given(instrumentReferenceService.activeInstruments())
        .willReturn(List.of(EURONEXT_ETF_ON_YAHOO));
    store("ZZ0000000005.XPAR", PRICE_DATE, "100.00000", "EURONEXT");
    store("ZZYAH.PA", LocalDate.parse("2026-11-06"), "100.00000", "YAHOO");

    checker.runIntegrityCheck(PRICE_DATE);

    then(notificationService).shouldHaveNoInteractions();
  }

  private static String tooFewPriceSources(String instrument, String currentSource) {
    return ("  TOO FEW PRICE SOURCES: %s has current prices from 1 of the 2 sources it needs (%s):"
            + " add a source to the instrument or repair its feed")
        .formatted(instrument, currentSource);
  }

  private void store(String key, LocalDate date, String value, String provider) {
    fundValues.save(aFundValue(key, date, new BigDecimal(value), provider));
  }

  private void store(String key, LocalDate date, String value) {
    fundValues.save(aFundValue(key, date, new BigDecimal(value)));
  }

  private void storeParameter(
      InvestmentParameter parameter, LocalDate effectiveDate, String value) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter (effective_date, parameter_name, numeric_value)
            VALUES (:effectiveDate, :name, :numericValue)
            """)
        .param("effectiveDate", effectiveDate)
        .param("name", parameter.name())
        .param("numericValue", new BigDecimal(value))
        .update();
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
