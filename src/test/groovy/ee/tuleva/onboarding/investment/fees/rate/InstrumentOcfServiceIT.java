package ee.tuleva.onboarding.investment.fees.rate;

import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.AGREEMENT;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.PUBLISHED_FALLBACK;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.STANDARD_AFTER_AGREEMENT;
import static ee.tuleva.onboarding.investment.fees.rate.RateStatus.PROVISIONAL;
import static ee.tuleva.onboarding.investment.fees.rate.RateStatus.RESOLVED;
import static ee.tuleva.onboarding.investment.fees.rate.RebateKind.FIXED;
import static ee.tuleva.onboarding.investment.fees.rate.RebateKind.FIXED_NET;
import static ee.tuleva.onboarding.investment.fees.rate.RebateKind.NONE;
import static ee.tuleva.onboarding.investment.fees.rate.RebateKind.TIERED_VOLUME;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static java.time.ZoneOffset.UTC;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.investment.InvestmentStackConfiguration;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

@DataJpaTest
@Import(InvestmentStackConfiguration.class)
class InstrumentOcfServiceIT {

  private static final String ISIN = "ZZ0000000001";
  private static final String SECOND_ISIN = "ZZ0000000002";
  private static final String THIRD_ISIN = "ZZ0000000003";
  private static final String FOURTH_ISIN = "ZZ0000000004";
  private static final BigDecimal PUBLISHED_OCF = new BigDecimal("0.0007");
  private static final String NO_VOLUME_FOR_BOTH_FUNDS =
      "the month's volume cannot be measured: a fund named in the agreement has no published NAV"
          + " for the day, funds=[TUK75, TUV100]";
  private static final RecursiveComparisonConfiguration IGNORING_ID_AMOUNTS_BY_VALUE =
      RecursiveComparisonConfiguration.builder()
          .withIgnoredFields("id")
          .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
          .build();
  private static final RecursiveComparisonConfiguration IGNORING_AGREEMENT_AMOUNTS_BY_VALUE =
      RecursiveComparisonConfiguration.builder()
          .withIgnoredFields("agreementId")
          .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
          .build();
  private static final RecursiveComparisonConfiguration AMOUNTS_BY_VALUE =
      RecursiveComparisonConfiguration.builder()
          .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
          .build();
  private static final YearMonth APRIL = YearMonth.of(2026, 4);
  private static final LocalDate APRIL_28 = LocalDate.of(2026, 4, 28);
  private static final LocalDate APRIL_29 = LocalDate.of(2026, 4, 29);
  private static final LocalDate APRIL_30 = LocalDate.of(2026, 4, 30);
  private static final YearMonth MAY = YearMonth.of(2026, 5);
  private static final LocalDate FRIDAY_MAY_29 = LocalDate.of(2026, 5, 29);
  private static final String GATED_FIXED_NET =
      "{\"net\":\"0.00050000\",\"minimum\":\"50000000.00\",\"minimumCurrency\":\"EUR\","
          + "\"funds\":[\"TUK75\",\"TUV100\"]}";

  @Autowired private FundValueProvider fundValueProvider;
  @Autowired private SettledHoldings settledHoldings;

  @Autowired private InstrumentOcfService service;
  @Autowired private AccrualRates accrualRates;
  @Autowired private NavReportRepository navReportRepository;
  @Autowired private JdbcClient jdbcClient;

  @BeforeEach
  void aSyntheticInstrumentAndNoExchangeRateUnlessATestGivesOne() {
    inTheInstrumentReference(ISIN);
    given(fundValueProvider.getLatestValue(any(), any())).willReturn(Optional.empty());
  }

  @Test
  void aGatedFixedNetAgreementGivesTheAgreedNetOnceTheHoldingIsAboveTheGate() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(APRIL_30, TUK75, "30000000.00");
    heldOn(APRIL_30, TUV100, "25000000.00");

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0,
                ISIN,
                APRIL,
                PUBLISHED_OCF,
                new BigDecimal("0.0005"),
                AGREEMENT,
                null,
                FIXED_NET));
    assertThat(storedVolume()).isEqualByComparingTo("55000000.00");
  }

  @Test
  void belowTheGateTheFundPaysThePublishedOcf() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(APRIL_30, TUK75, "20000000.00");
    heldOn(APRIL_30, TUV100, "20000000.00");

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, AGREEMENT, null, FIXED_NET));
  }

  @Test
  void theMonthsVolumeIsTheLastPublishedDayTheInstrumentWasStillHeld() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(APRIL_28, TUK75, "60000000.00");
    heldOn(APRIL_29, TUK75, "0.00");
    heldOn(APRIL_30, TUK75, "0.00");
    heldOn(APRIL_28, TUV100, "0.00");
    heldOn(APRIL_29, TUV100, "0.00");
    heldOn(APRIL_30, TUV100, "0.00");

    service.resolve(APRIL);

    assertThat(storedVolume()).isEqualByComparingTo("60000000.00");
    assertThat(storedVolumeNavDate()).isEqualTo(APRIL_28);
  }

  @Test
  void aUsdGateIsConvertedAtTheExchangeRateOfTheDayTheVolumeWasMeasured() {
    givenAnAgreement(
        "FIXED_NET",
        "{\"net\":\"0.00050000\",\"minimum\":\"55000000.00\",\"minimumCurrency\":\"USD\","
            + "\"funds\":[\"TUK75\",\"TUV100\"]}");
    heldOn(APRIL_28, TUK75, "30000000.00");
    heldOn(APRIL_28, TUV100, "20000000.00");
    heldOn(APRIL_29, TUK75, "0.00");
    heldOn(APRIL_29, TUV100, "0.00");
    heldOn(APRIL_30, TUK75, "0.00");
    heldOn(APRIL_30, TUV100, "0.00");
    given(fundValueProvider.getLatestValue("EURUSD.FOREX", APRIL_28))
        .willReturn(
            Optional.of(
                new FundValue(
                    "EURUSD.FOREX", APRIL_28, new BigDecimal("1.10"), "EODHD", Instant.EPOCH)));

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0,
                ISIN,
                APRIL,
                PUBLISHED_OCF,
                new BigDecimal("0.0005"),
                AGREEMENT,
                null,
                FIXED_NET));
    assertThat(storedEurUsd()).isEqualByComparingTo("1.10");
    assertThat(storedVolumeNavDate()).isEqualTo(APRIL_28);
  }

  @Test
  void anInstrumentNotHeldAnyDayOfTheMonthIsMeasuredAtZeroRatherThanFallingBack() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(APRIL_30, TUK75, "0.00");
    heldOn(APRIL_30, TUV100, "0.00");

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, AGREEMENT, null, FIXED_NET));
    assertThat(storedVolume()).isEqualByComparingTo("0.00");
    assertThat(
            jdbcClient
                .sql("SELECT volume_nav_date FROM investment_instrument_fee_rate")
                .query()
                .singleRow())
        .containsEntry("volume_nav_date", null);
  }

  @Test
  void aUsdTierWithoutAnExchangeRateFallsBackToThePublishedOcfAndSaysWhy() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"110000000\",\"currency\":\"USD\",\"rateBelow\":\"0.0002\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    heldOn(APRIL_30, TUK75, "80000000.00");

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0,
                ISIN,
                APRIL,
                PUBLISHED_OCF,
                PUBLISHED_OCF,
                PUBLISHED_FALLBACK,
                "the tiered agreement's USD threshold needs the EUR/USD rate",
                TIERED_VOLUME));
  }

  @Test
  void aMonthFailsUntilEachNamedFundHasPublishedTheNavOfTheMonthsLastWorkingDay() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(APRIL_29, TUK75, "30000000.00");
    heldOn(APRIL_30, TUK75, "30000000.00");
    heldOn(APRIL_29, TUV100, "25000000.00");

    assertThatThrownBy(() -> service.resolve(APRIL))
        .isInstanceOf(MonthNavNotYetPublishedException.class);
    assertThat(storedRates()).isZero();
  }

  @Test
  void aMonthEndingOnAWeekendIsMeasuredOnTheNavOfItsLastWorkingDay() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(FRIDAY_MAY_29, TUK75, "30000000.00");
    heldOn(FRIDAY_MAY_29, TUV100, "25000000.00");

    var rate = service.resolve(MAY).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0, ISIN, MAY, PUBLISHED_OCF, new BigDecimal("0.0005"), AGREEMENT, null, FIXED_NET));
    assertThat(storedVolumeNavDate()).isEqualTo(FRIDAY_MAY_29);
  }

  @Test
  void aGatedAgreementInAMonthWithNoPublishedNavFallsBackToThePublishedOcfAndSaysWhy() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(fallback(NO_VOLUME_FOR_BOTH_FUNDS, FIXED_NET));
  }

  @Test
  void aNamedFundWithNoPublishedCalculationOnTheDayFallsBackRatherThanLeavingItsHoldingOut() {
    givenAnAgreement("FIXED_NET", GATED_FIXED_NET);
    heldOn(APRIL_30, TUK75, "60000000.00");

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(fallback(NO_VOLUME_FOR_BOTH_FUNDS, FIXED_NET));
  }

  @Test
  void aRebateOutsideZeroAndThePublishedOcfFallsBackInsteadOfStoppingTheRun() {
    givenAnAgreement("FIXED", "{\"rate\":\"-0.00020000\"}");

    var rate = service.resolve(APRIL).getFirst();

    assertThat(rate)
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            fallback(
                "the agreement gives a rebate outside zero and the published OCF:"
                    + " rebate=-0.00020000, publishedOcf=0.00070000",
                FIXED));
  }

  @Test
  void anAgreementWhoseTermsAreJsonNullFallsBackWithoutStoppingTheOthers() {
    givenAnAgreement("FIXED", "null");
    inTheInstrumentReference(SECOND_ISIN);
    givenAnAgreement(SECOND_ISIN, "FIXED", "{\"rate\":\"0.00010000\"}");

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(
            fallback("the agreement could not be applied: IllegalArgumentException", FIXED),
            new InstrumentRate(
                0,
                SECOND_ISIN,
                APRIL,
                PUBLISHED_OCF,
                new BigDecimal("0.0006"),
                AGREEMENT,
                null,
                FIXED));
  }

  @Test
  void anAgreementThatCannotBeReadFallsBackWithItsReasonBesideTheAgreementsThatCan() {
    givenAnAgreement(
        "FIXED",
        "{\"rate\":\"0.00010000\",\"minimum\":\"1.00\",\"minimumCurrency\":\"EUR\","
            + "\"funds\":[\"TUK7\"]}");
    inTheInstrumentReference(SECOND_ISIN);
    givenAnAgreement(SECOND_ISIN, "FIXED", "{\"rate\":");
    inTheInstrumentReference(THIRD_ISIN);
    givenAnAgreement(
        THIRD_ISIN,
        "FIXED",
        "{\"rate\":\"0.00010000\",\"minimum\":\"1.00\",\"minimumCurrency\":\"GBP\","
            + "\"funds\":[\"TUK75\"]}");
    inTheInstrumentReference(FOURTH_ISIN);
    givenAnAgreement(FOURTH_ISIN, "NONE", "{}");
    heldOn(APRIL_30, TUK75, "30000000.00");

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(
            fallback(ISIN, "the agreement could not be applied: IllegalArgumentException", FIXED),
            fallback(
                SECOND_ISIN,
                "the agreement could not be applied: UnexpectedEndOfInputException",
                FIXED),
            fallback(
                THIRD_ISIN, "the agreement could not be applied: IllegalArgumentException", FIXED),
            new InstrumentRate(
                0, FOURTH_ISIN, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, AGREEMENT, null, NONE));
  }

  @Test
  void anAgreementEndingOnTheMonthEndDecidesTheMonthAndItsSuccessorFromTheNextMonthDoesNot() {
    givenAnAgreement("FIXED", "{\"rate\":\"0.00010000\"}");
    jdbcClient
        .sql("UPDATE investment_instrument_fee SET valid_to = :monthEnd WHERE isin = :isin")
        .param("monthEnd", APRIL_30)
        .param("isin", ISIN)
        .update();
    givenAnAgreement(ISIN, "NONE", "{}", MAY.atDay(1));
    var aprilRate =
        new InstrumentRate(
            0, ISIN, APRIL, PUBLISHED_OCF, new BigDecimal("0.0006"), AGREEMENT, null, FIXED);

    var resolved = service.resolve(APRIL);

    assertThat(resolved)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(aprilRate);
    assertThat(service.ratesFor(APRIL).get(ISIN))
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(aprilRate);
    assertThat(service.isinsWithAnAgreementOn(APRIL_30)).containsExactly(ISIN);
  }

  @Test
  void aReaderStoresNoRateSoOnlyTheRateJobSettlesAMonth() {
    givenAnAgreement("NONE", "{}");

    assertThat(service.ratesFor(APRIL)).isEmpty();
    assertThat(storedRates()).isZero();
    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isFalse();
  }

  @Test
  void anAgreementEnteredAfterTheMonthWasResolvedLeavesItUnresolvedUntilTheJobResolvesItAgain() {
    givenAnAgreement("NONE", "{}");
    service.resolve(APRIL);
    inTheInstrumentReference(SECOND_ISIN);
    givenAnAgreement(SECOND_ISIN, "NONE", "{}");

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isFalse();

    service.resolve(APRIL);

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isTrue();
    assertThat(service.ratesFor(APRIL)).containsOnlyKeys(ISIN, SECOND_ISIN);
  }

  @Test
  void aMonthIsResolvedOnlyByRatesStoredAfterItClosed() {
    givenAnAgreement("NONE", "{}");
    service.resolve(APRIL);
    jdbcClient
        .sql("UPDATE investment_instrument_fee_rate SET created_at = :midApril")
        .param("midApril", Timestamp.from(APRIL.atDay(15).atStartOfDay().toInstant(UTC)))
        .update();

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isFalse();

    service.resolve(APRIL);

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isTrue();
  }

  @Test
  void aMonthIsResolvedOnlyOnceEveryAgreementThatDecidedOneOfItsDaysHasARate() {
    givenAnAgreement("NONE", "{}");
    givenAnAgreement(ISIN, "FIXED", "{\"rate\":\"0.00010000\"}", APRIL.atDay(15));
    service.resolve(APRIL);
    jdbcClient
        .sql(
            """
            DELETE FROM investment_instrument_fee_rate WHERE instrument_fee_id =
              (SELECT id FROM investment_instrument_fee WHERE rebate_kind = 'NONE')
            """)
        .update();

    assertThat(service.ratesFor(APRIL)).containsOnlyKeys(ISIN);
    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isFalse();

    service.resolve(APRIL);

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isTrue();
  }

  @Test
  void theRatesAppliedInAMonthAreThoseOfEveryAgreementThatDecidedOneOfItsDays() {
    givenAnAgreement("NONE", "{}");
    service.resolve(MAY);
    givenAnAgreement(ISIN, "FIXED", "{\"rate\":\"0.00010000\"}", APRIL.atDay(15));
    var april = service.resolve(APRIL);

    assertThat(service.dailyRatesFor(APRIL).ratesAppliedDuringTheMonth())
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactlyElementsOf(april);
    assertThat(service.dailyRatesFor(MAY).ratesAppliedDuringTheMonth()).isEmpty();
  }

  @Test
  void aMonthAlreadyResolvedIsReadRatherThanComputedAgain() {
    givenAnAgreement("NONE", "{}");
    var resolved = service.resolve(APRIL);

    var read = service.ratesFor(APRIL).get(ISIN);

    assertThat(read.id()).isEqualTo(resolved.getFirst().id());
    assertThat(storedRates()).isEqualTo(1);
  }

  @Test
  void aDeliberateRerunAppendsAndTheNewestRowIsTheOneRead() {
    givenAnAgreement("NONE", "{}");
    service.resolve(APRIL);
    var rerun = service.resolve(APRIL);

    assertThat(storedRates()).isEqualTo(2);
    assertThat(service.ratesFor(APRIL).get(ISIN).id()).isEqualTo(rerun.getFirst().id());
  }

  @Test
  void anAgreementReplacedAfterItsMonthWasResolvedReopensTheMonthUntilTheJobResolvesItAgain() {
    givenAnAgreement("NONE", "{}");
    service.resolve(APRIL);
    jdbcClient
        .sql("UPDATE investment_instrument_fee SET valid_to = valid_from WHERE isin = :isin")
        .param("isin", ISIN)
        .update();
    givenAnAgreement(ISIN, "FIXED", "{\"rate\":\"0.00010000\"}", LocalDate.of(2026, 1, 2));

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isFalse();

    service.resolve(APRIL);

    assertThat(service.hasRatesResolvedAfterItClosed(APRIL)).isTrue();
    assertThat(service.ratesFor(APRIL).get(ISIN))
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, new BigDecimal("0.0006"), AGREEMENT, null, FIXED));
  }

  @Test
  void anAgreementEndingMidMonthIsResolvedForTheMonthAndItsPublishedOcfAppliesAfterIt() {
    givenAnAgreement("FIXED", "{\"rate\":\"0.00010000\"}");
    endTheAgreementOn(APRIL.atDay(15));

    var resolved = service.resolve(APRIL);
    var rates = service.dailyRatesFor(APRIL);

    assertThat(rates.on(ISIN, APRIL.atDay(15)))
        .get()
        .usingRecursiveComparison(IGNORING_AGREEMENT_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new ApplicableRate(
                ISIN,
                0,
                resolved.getFirst().id(),
                PUBLISHED_OCF,
                new BigDecimal("0.0006"),
                AGREEMENT,
                null));
    assertThat(rates.on(ISIN, APRIL_28))
        .get()
        .usingRecursiveComparison(IGNORING_AGREEMENT_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new ApplicableRate(
                ISIN,
                0,
                null,
                PUBLISHED_OCF,
                PUBLISHED_OCF,
                STANDARD_AFTER_AGREEMENT,
                ("its agreement ended on 2026-04-15, so the published OCF applies after it; enter the new"
                    + " agreement if there is one")));
    assertThat(service.ratesFor(APRIL)).isEmpty();
  }

  @Test
  void anAgreementThatEndedBeforeTheMonthIsNotResolvedForIt() {
    givenAnAgreement("NONE", "{}");
    endTheAgreementOn(LocalDate.of(2026, 3, 31));

    assertThat(service.resolve(APRIL)).isEmpty();
  }

  private void endTheAgreementOn(LocalDate validTo) {
    jdbcClient
        .sql("UPDATE investment_instrument_fee SET valid_to = :validTo WHERE isin = :isin")
        .param("validTo", validTo)
        .param("isin", ISIN)
        .update();
  }

  @Test
  void aRateIsNotReadOnceItsAgreementNoLongerCoversTheMonthEnd() {
    givenAnAgreement("NONE", "{}");
    service.resolve(APRIL);
    jdbcClient
        .sql("UPDATE investment_instrument_fee SET valid_to = DATE '2026-04-15' WHERE isin = :isin")
        .param("isin", ISIN)
        .update();

    assertThat(service.ratesFor(APRIL)).isEmpty();
  }

  @Test
  void aLaterAgreementBeginningInTheMonthBesideAnOpenOneReplacesItsRateOnlyOnceResolvedAgain() {
    givenAnAgreement("NONE", "{}");
    service.resolve(APRIL);
    givenAnAgreement(ISIN, "FIXED", "{\"rate\":\"0.00010000\"}", APRIL.atDay(15));

    assertThat(service.ratesFor(APRIL)).doesNotContainKey(ISIN);

    service.resolve(APRIL);

    assertThat(service.ratesFor(APRIL).get(ISIN))
        .usingRecursiveComparison(IGNORING_ID_AMOUNTS_BY_VALUE)
        .isEqualTo(
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, new BigDecimal("0.0006"), AGREEMENT, null, FIXED));
  }

  @Test
  void anOpenAgreementReplacedBeforeTheMonthBeganIsNotResolvedBesideItsSuccessor() {
    givenAnAgreement("NONE", "{}");
    givenAnAgreement(ISIN, "FIXED", "{\"rate\":\"0.00010000\"}", APRIL.atDay(15));

    assertThat(service.resolve(APRIL))
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactlyInAnyOrder(
            new InstrumentRate(0, ISIN, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, AGREEMENT, null, NONE),
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, new BigDecimal("0.0006"), AGREEMENT, null, FIXED));
    assertThat(service.resolve(MAY))
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(
            new InstrumentRate(
                0, ISIN, MAY, PUBLISHED_OCF, new BigDecimal("0.0006"), AGREEMENT, null, FIXED));
  }

  @Test
  void aMonthWhoseInputsCannotBeReadFailsRatherThanStoringAFallbackThatWouldSettleIt() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"110000000\",\"currency\":\"USD\",\"rateBelow\":\"0.0002\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    heldOn(APRIL_30, TUK75, "80000000.00");
    given(fundValueProvider.getLatestValue(any(), any()))
        .willThrow(new DataAccessResourceFailureException("synthetic outage"));

    assertThatThrownBy(() -> service.resolve(APRIL))
        .isInstanceOf(DataAccessResourceFailureException.class);
    assertThat(storedRates()).isZero();
  }

  @Test
  void aPriceProviderRejectingTheRequestFailsTheMonthRatherThanBeingReadAsAnUnreadableAgreement() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"110000000\",\"currency\":\"USD\",\"rateBelow\":\"0.0002\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    heldOn(APRIL_30, TUK75, "80000000.00");
    given(fundValueProvider.getLatestValue(any(), any()))
        .willThrow(new IllegalArgumentException("synthetic rejection"));

    assertThatThrownBy(() -> service.resolve(APRIL)).isInstanceOf(IllegalArgumentException.class);
    assertThat(storedRates()).isZero();
  }

  @Test
  void anAgreementWithoutAProviderAgreementIsNotAccruedAndIsNamedInstead() {
    givenAnAgreement("FIXED", "{\"rate\":\"0.00020000\"}");

    assertThat(accrualRates.on(APRIL_29)).isEmpty();
    assertThat(accrualRates.isinsWithoutAProviderAgreementOn(APRIL_29)).containsExactly(ISIN);
  }

  @Test
  void aDayOfAMonthResolvedAfterItClosedAccruesAtTheResolvedRate() {
    givenAnAgreement("FIXED", "{\"rate\":\"0.00020000\"}");
    var providerAgreementId = linkedToAProviderAgreement();
    var rateId = service.resolve(APRIL).getFirst().id();

    assertThat(accrualRates.on(APRIL_29))
        .usingRecursiveFieldByFieldElementComparator(AMOUNTS_BY_VALUE)
        .containsExactly(
            new AccrualRate(
                agreementId(),
                ISIN,
                providerAgreementId,
                RESOLVED,
                rateId,
                new BigDecimal("0.0002"),
                ZERO,
                AGREEMENT));
    assertThat(accrualRates.isinsWithoutAProviderAgreementOn(APRIL_29)).isEmpty();
  }

  @Test
  void withoutAResolvedRateTheDayAccruesAtAProvisionalRateFromTheAgreementInForce() {
    givenAnAgreement("FIXED", "{\"rate\":\"0.00020000\"}");
    var providerAgreementId = linkedToAProviderAgreement();

    assertThat(accrualRates.on(APRIL_29))
        .usingRecursiveFieldByFieldElementComparator(AMOUNTS_BY_VALUE)
        .containsExactly(
            new AccrualRate(
                agreementId(),
                ISIN,
                providerAgreementId,
                PROVISIONAL,
                null,
                new BigDecimal("0.0002"),
                ZERO,
                AGREEMENT));
    assertThat(storedRates()).isZero();
  }

  @Test
  void aProvisionalTieredRateMeasuresTheMonthsVolumeOnTheLastNavUpToTheDay() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"50000000\",\"currency\":\"EUR\",\"rateBelow\":\"0.0003\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    linkedToAProviderAgreement();
    heldOn(APRIL_28, TUK75, "80000000.00");
    heldOn(APRIL_30, TUK75, "20000000.00");

    assertThat(accrualRates.on(APRIL_29))
        .singleElement()
        .satisfies(
            rate -> {
              assertThat(rate.status()).isEqualTo(PROVISIONAL);
              assertThat(rate.rebateRate()).isEqualByComparingTo("0.000225");
            });
  }

  @Test
  void beforeTheMonthsFirstNavAProvisionalTieredRateMeasuresThePreviousMonthsLastNav() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"50000000\",\"currency\":\"EUR\",\"rateBelow\":\"0.0003\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    linkedToAProviderAgreement();
    heldOn(APRIL_28, TUK75, "20000000.00");
    heldOn(APRIL_30, TUK75, "80000000.00");

    assertThat(accrualRates.on(LocalDate.of(2026, 5, 1)))
        .singleElement()
        .satisfies(
            rate -> {
              assertThat(rate.status()).isEqualTo(PROVISIONAL);
              assertThat(rate.rebateRate()).isEqualByComparingTo("0.000225");
            });
  }

  @Test
  void aProvisionalTieredRateWithoutANavInTheMonthOrThePreviousOneFallsBackToThePublishedOcf() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"50000000\",\"currency\":\"EUR\",\"rateBelow\":\"0.0003\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    linkedToAProviderAgreement();

    assertThat(accrualRates.on(APRIL_29))
        .singleElement()
        .satisfies(
            rate -> {
              assertThat(rate.status()).isEqualTo(PROVISIONAL);
              assertThat(rate.rateBasis()).isEqualTo(PUBLISHED_FALLBACK);
            });
  }

  @Test
  void aResolvedRateCarriesTheBasisItWasStoredOn() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"50000000\",\"currency\":\"EUR\",\"rateBelow\":\"0.0003\","
            + "\"rateAbove\":\"0.0001\",\"funds\":[\"TUK75\"]}");
    linkedToAProviderAgreement();
    service.resolve(APRIL);
    jdbcClient
        .sql("UPDATE investment_instrument_fee_rate SET rate_basis = 'PUBLISHED_FALLBACK'")
        .update();

    assertThat(accrualRates.on(APRIL_29))
        .singleElement()
        .satisfies(
            rate -> {
              assertThat(rate.status()).isEqualTo(RESOLVED);
              assertThat(rate.rateBasis()).isEqualTo(PUBLISHED_FALLBACK);
            });
  }

  @Test
  void aProvisionalRateTakesTheExchangeRateOfTheDayWhenNoVolumeDatesIt() {
    givenAnAgreement(
        "TIERED_VOLUME",
        "{\"threshold\":\"110000000\",\"currency\":\"USD\",\"rateBelow\":\"0.0002\","
            + "\"rateAbove\":\"0.0001\"}");
    linkedToAProviderAgreement();

    accrualRates.on(APRIL_29);

    then(fundValueProvider).should().getLatestValue("EURUSD.FOREX", APRIL_29);
  }

  @Test
  void aRateStoredBeforeTheMonthClosedLeavesTheDayProvisional() {
    givenAnAgreement("FIXED", "{\"rate\":\"0.00020000\"}");
    linkedToAProviderAgreement();
    service.resolve(APRIL);
    jdbcClient
        .sql("UPDATE investment_instrument_fee_rate SET created_at = :createdAt")
        .param("createdAt", Timestamp.from(Instant.parse("2026-04-29T12:00:00Z")))
        .update();

    assertThat(accrualRates.on(APRIL_29))
        .singleElement()
        .satisfies(rate -> assertThat(rate.status()).isEqualTo(PROVISIONAL));
  }

  @Test
  void belowTheProvidersMinimumEveryEtfUnderItsAgreementGetsNoRebateThatMonth() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    valuedAt(APRIL_30, "49999999.99", APRIL_30);

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, AGREEMENT, null, FIXED),
            new InstrumentRate(
                0, SECOND_ISIN, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, AGREEMENT, null, FIXED));
    assertThat(storedVolumes())
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("49999999.99"), new BigDecimal("49999999.99"));
  }

  @Test
  void belowTheProvidersMinimumAnEtfKeepsTheFeeItsAgreementInvoicesSeparately() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    jdbcClient
        .sql(
            "UPDATE investment_instrument_fee SET invoiced_fee_rate = 0.00010000 WHERE isin = :isin")
        .param("isin", ISIN)
        .update();
    valuedAt(APRIL_30, "49999999.99", APRIL_30);

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::isin, InstrumentRate::netOcf, InstrumentRate::rateBasis)
        .usingRecursiveFieldByFieldElementComparator(AMOUNTS_BY_VALUE)
        .containsExactly(
            tuple(ISIN, new BigDecimal("0.0008"), AGREEMENT),
            tuple(SECOND_ISIN, PUBLISHED_OCF, AGREEMENT));
  }

  @Test
  void atTheProvidersMinimumEachEtfUnderItsAgreementGetsItsOwnRebate() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    valuedAt(APRIL_30, "50000000.00", APRIL_30);

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(
            new InstrumentRate(
                0, ISIN, APRIL, PUBLISHED_OCF, new BigDecimal("0.0005"), AGREEMENT, null, FIXED),
            new InstrumentRate(
                0,
                SECOND_ISIN,
                APRIL,
                PUBLISHED_OCF,
                new BigDecimal("0.0004"),
                AGREEMENT,
                null,
                FIXED));
    assertThat(storedVolumes())
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("50000000.00"), new BigDecimal("50000000.00"));
  }

  @Test
  void aUsdMinimumIsConvertedAtTheEcbRateOfTheDateTheOfficialNavsWereValuedAt() {
    twoEtfsUnderAProviderWithAMinimumOf("55000000.00", "USD");
    valuedAt(APRIL_30, "50000000.00", APRIL_29);
    given(fundValueProvider.getLatestValue("EURUSD.ECB", APRIL_29))
        .willReturn(Optional.of(ecbRate(APRIL_29, "1.1000")));

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::netOcf)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("0.0005"), new BigDecimal("0.0004"));
    assertThat(storedEurUsds())
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("1.1000"), new BigDecimal("1.1000"));
  }

  @Test
  void aUsdValueWithinHalfACentOfTheMinimumMeetsItSinceTheMinimumIsHeldInWholeCents() {
    twoEtfsUnderAProviderWithAMinimumOf("55000000.00", "USD");
    valuedAt(APRIL_30, "49999999.99636364", APRIL_30);
    given(fundValueProvider.getLatestValue("EURUSD.ECB", APRIL_30))
        .willReturn(Optional.of(ecbRate(APRIL_30, "1.1000")));

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::netOcf)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("0.0005"), new BigDecimal("0.0004"));
  }

  @Test
  void aValueExactlyHalfACentShortOfAEurMinimumRoundsUpToMeetIt() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    valuedAt(APRIL_30, "49999999.995", APRIL_30);

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::netOcf)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("0.0005"), new BigDecimal("0.0004"));
  }

  @Test
  void aUsdValueACentShortOfTheMinimumStaysBelowIt() {
    twoEtfsUnderAProviderWithAMinimumOf("55000000.00", "USD");
    valuedAt(APRIL_30, "49999999.99", APRIL_30);
    given(fundValueProvider.getLatestValue("EURUSD.ECB", APRIL_30))
        .willReturn(Optional.of(ecbRate(APRIL_30, "1.1000")));

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::netOcf)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(PUBLISHED_OCF, PUBLISHED_OCF);
  }

  @Test
  void aUsdMinimumWithoutTheEcbRateOfTheOfficialNavsDateFallsBackAndSaysWhy() {
    twoEtfsUnderAProviderWithAMinimumOf("55000000.00", "USD");
    valuedAt(APRIL_30, "50000000.00", APRIL_29);

    var rates = service.resolve(APRIL);

    var reason =
        "the provider's USD minimum has no ECB rate on its holdings' NAV date: navDate=2026-04-29";
    assertThat(rates)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(fallback(reason, FIXED), fallback(SECOND_ISIN, reason, FIXED));
  }

  @Test
  void nothingHeldIsBelowAUsdMinimumWithoutNeedingAnExchangeRate() {
    twoEtfsUnderAProviderWithAMinimumOf("55000000.00", "USD");
    given(settledHoldings.valuedOn(Set.of(ISIN, SECOND_ISIN), APRIL_30))
        .willReturn(Optional.of(new ValuedHoldings(ZERO, null)));

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::netOcf, InstrumentRate::rateBasis)
        .usingRecursiveFieldByFieldElementComparator(AMOUNTS_BY_VALUE)
        .containsExactly(tuple(PUBLISHED_OCF, AGREEMENT), tuple(PUBLISHED_OCF, AGREEMENT));
  }

  @Test
  void holdingsThatCannotBeValuedAtTheirOfficialNavsFallBackAndSayWhy() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");

    var rates = service.resolve(APRIL);

    var reason =
        "the provider's holdings cannot be valued at their official NAVs for its minimum: day=2026-04-30";
    assertThat(rates)
        .usingRecursiveFieldByFieldElementComparator(IGNORING_ID_AMOUNTS_BY_VALUE)
        .containsExactly(fallback(reason, FIXED), fallback(SECOND_ISIN, reason, FIXED));
  }

  @Test
  void anEtfUnderAnotherProviderIsNeitherGatedByTheMinimumNorCountedTowardsIt() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    inTheInstrumentReference(THIRD_ISIN);
    givenAnAgreement(THIRD_ISIN, "FIXED", "{\"rate\":\"0.00010000\"}");
    linkedToAProviderAgreement(THIRD_ISIN, "Another synthetic provider");
    valuedAt(APRIL_30, "1.00", APRIL_30);

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::isin, InstrumentRate::netOcf)
        .usingRecursiveFieldByFieldElementComparator(AMOUNTS_BY_VALUE)
        .containsExactly(
            tuple(ISIN, PUBLISHED_OCF),
            tuple(SECOND_ISIN, PUBLISHED_OCF),
            tuple(THIRD_ISIN, new BigDecimal("0.0006")));
  }

  @Test
  void aMinimumOfALaterVersionDoesNotGateTheMonthsBeforeIt() {
    var providerAgreementId = twoEtfsUnderAProviderWithAMinimumOf(null, null);
    aVersion(providerAgreementId, LocalDate.of(2026, 5, 1), "50000000.00", "EUR");

    var rates = service.resolve(APRIL);

    assertThat(rates)
        .extracting(InstrumentRate::netOcf)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("0.0005"), new BigDecimal("0.0004"));
    then(settledHoldings).shouldHaveNoInteractions();
  }

  @Test
  void aProvisionalRateIsGatedOnTheProvidersHoldingsOfTheDay() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    valuedAt(APRIL_29, "1.00", APRIL_29);

    assertThat(accrualRates.on(APRIL_29))
        .extracting(AccrualRate::isin, AccrualRate::status, AccrualRate::rebateRate)
        .usingRecursiveFieldByFieldElementComparator(AMOUNTS_BY_VALUE)
        .containsExactly(tuple(ISIN, PROVISIONAL, ZERO), tuple(SECOND_ISIN, PROVISIONAL, ZERO));
  }

  @Test
  void anAgreementMeasuringItsOwnVolumeKeepsItOnceTheProvidersMinimumIsReached() {
    twoEtfsUnderAProviderWithAMinimumOf("50000000.00", "EUR");
    jdbcClient
        .sql(
            "UPDATE investment_instrument_fee SET rebate_kind = 'FIXED_NET', rebate_terms = :terms"
                + " WHERE isin = :isin")
        .param("terms", GATED_FIXED_NET)
        .param("isin", ISIN)
        .update();
    heldOn(APRIL_30, TUK75, "30000000.00");
    heldOn(APRIL_30, TUV100, "25000000.00");
    valuedAt(APRIL_30, "60000000.00", APRIL_30);

    service.resolve(APRIL);

    assertThat(storedVolumes())
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(new BigDecimal("55000000.00"), new BigDecimal("60000000.00"));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "SPRING_PROFILES_ACTIVE", matches = ".*(pg|ci).*")
  void aProviderVersionWithAMinimumButNoCurrencyIsRefused() {
    var providerAgreementId = twoEtfsUnderAProviderWithAMinimumOf(null, null);

    assertThatThrownBy(
            () -> aVersion(providerAgreementId, LocalDate.of(2026, 5, 1), "50000000.00", null))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private long twoEtfsUnderAProviderWithAMinimumOf(String minimum, String currency) {
    inTheInstrumentReference(SECOND_ISIN);
    givenAnAgreement(ISIN, "FIXED", "{\"rate\":\"0.00020000\"}");
    givenAnAgreement(SECOND_ISIN, "FIXED", "{\"rate\":\"0.00030000\"}");
    var providerAgreementId = linkedToAProviderAgreement(ISIN, "Synthetic provider");
    linkTo(providerAgreementId, SECOND_ISIN);
    aVersion(providerAgreementId, LocalDate.of(2026, 1, 1), minimum, currency);
    return providerAgreementId;
  }

  private void aVersion(
      long providerAgreementId, LocalDate validFrom, String minimum, String currency) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_provider_agreement_version
              (provider_agreement_id, accrual_method, valid_from, minimum_volume,
               minimum_volume_currency)
            VALUES (:providerAgreementId, 'MONTH_END_HOLDING_ACT_365', :validFrom, :minimum,
                    :currency)
            """)
        .param("providerAgreementId", providerAgreementId)
        .param("validFrom", validFrom)
        .param("minimum", minimum == null ? null : new BigDecimal(minimum))
        .param("currency", currency)
        .update();
  }

  private long linkedToAProviderAgreement(String isin, String providerName) {
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql("INSERT INTO investment_provider_agreement (name) VALUES (:name)")
        .param("name", providerName)
        .update(keyHolder, "id");
    var providerAgreementId = requireNonNull(keyHolder.getKey()).longValue();
    linkTo(providerAgreementId, isin);
    return providerAgreementId;
  }

  private void linkTo(long providerAgreementId, String isin) {
    jdbcClient
        .sql(
            "UPDATE investment_instrument_fee SET provider_agreement_id = :providerAgreementId"
                + " WHERE isin = :isin")
        .param("providerAgreementId", providerAgreementId)
        .param("isin", isin)
        .update();
  }

  private void valuedAt(LocalDate day, String valueEur, LocalDate navDate) {
    given(settledHoldings.valuedOn(Set.of(ISIN, SECOND_ISIN), day))
        .willReturn(Optional.of(new ValuedHoldings(new BigDecimal(valueEur), navDate)));
  }

  private static FundValue ecbRate(LocalDate day, String usdPerEur) {
    return new FundValue(
        "EURUSD.ECB", day, new BigDecimal(usdPerEur), "ECB", Instant.parse("2026-05-04T15:00:00Z"));
  }

  private List<BigDecimal> storedVolumes() {
    return jdbcClient
        .sql("SELECT volume_eur FROM investment_instrument_fee_rate ORDER BY isin")
        .query(BigDecimal.class)
        .list();
  }

  private List<BigDecimal> storedEurUsds() {
    return jdbcClient
        .sql("SELECT eur_usd FROM investment_instrument_fee_rate ORDER BY isin")
        .query(BigDecimal.class)
        .list();
  }

  private long linkedToAProviderAgreement() {
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql("INSERT INTO investment_provider_agreement (name) VALUES ('Synthetic provider')")
        .update(keyHolder, "id");
    var providerAgreementId = requireNonNull(keyHolder.getKey()).longValue();
    jdbcClient
        .sql("UPDATE investment_instrument_fee SET provider_agreement_id = :providerAgreementId")
        .param("providerAgreementId", providerAgreementId)
        .update();
    return providerAgreementId;
  }

  private long agreementId() {
    return jdbcClient
        .sql("SELECT id FROM investment_instrument_fee WHERE isin = :isin")
        .param("isin", ISIN)
        .query(Long.class)
        .single();
  }

  private void inTheInstrumentReference(String isin) {
    jdbcClient
        .sql(
            """
            INSERT INTO instrument_reference (isin, display_name, instrument_type, asset_class)
            VALUES (:isin, :isin, 'FUND', 'equity')
            """)
        .param("isin", isin)
        .update();
  }

  private void givenAnAgreement(String rebateKind, String rebateTerms) {
    givenAnAgreement(ISIN, rebateKind, rebateTerms);
  }

  private void givenAnAgreement(String isin, String rebateKind, String rebateTerms) {
    givenAnAgreement(isin, rebateKind, rebateTerms, LocalDate.of(2026, 1, 1));
  }

  private void givenAnAgreement(
      String isin, String rebateKind, String rebateTerms, LocalDate validFrom) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_instrument_fee
              (isin, published_ocf, rebate_kind, rebate_terms, valid_from)
            VALUES (:isin, 0.00070000, :rebateKind, :rebateTerms, :validFrom)
            """)
        .param("isin", isin)
        .param("rebateKind", rebateKind)
        .param("rebateTerms", rebateTerms)
        .param("validFrom", validFrom)
        .update();
  }

  private void heldOn(LocalDate navDate, TulevaFund fund, String marketValue) {
    navReportRepository.save(
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode(fund.getCode())
            .accountType("SECURITY")
            .accountName("Synthetic holding")
            .accountId(ISIN)
            .marketValue(new BigDecimal(marketValue))
            .calculationId(UUID.randomUUID())
            .publishedAt(navDate.atTime(16, 0).toInstant(UTC))
            .build());
  }

  private static InstrumentRate fallback(String reason, RebateKind rebateKind) {
    return fallback(ISIN, reason, rebateKind);
  }

  private static InstrumentRate fallback(String isin, String reason, RebateKind rebateKind) {
    return new InstrumentRate(
        0, isin, APRIL, PUBLISHED_OCF, PUBLISHED_OCF, PUBLISHED_FALLBACK, reason, rebateKind);
  }

  private long storedRates() {
    return jdbcClient
        .sql("SELECT COUNT(*) FROM investment_instrument_fee_rate")
        .query(Long.class)
        .single();
  }

  private BigDecimal storedVolume() {
    return jdbcClient
        .sql("SELECT volume_eur FROM investment_instrument_fee_rate")
        .query(BigDecimal.class)
        .single();
  }

  private BigDecimal storedEurUsd() {
    return jdbcClient
        .sql("SELECT eur_usd FROM investment_instrument_fee_rate")
        .query(BigDecimal.class)
        .single();
  }

  private LocalDate storedVolumeNavDate() {
    return jdbcClient
        .sql("SELECT volume_nav_date FROM investment_instrument_fee_rate")
        .query(LocalDate.class)
        .single();
  }
}
