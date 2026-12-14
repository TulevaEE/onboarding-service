package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DECISION_REFERENCE_MISSING;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DUPLICATE_ROW;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MONITORING_THRESHOLD_NOT_BELOW_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NO_ROWS;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.OPTIMAL_RESERVE_NOT_ABOVE_MINIMUM;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.PR_MISSING;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.UNPARSEABLE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.UNREADABLE_ROW;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.VERSION_DATES_DIFFER_WITHIN_FUND;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.WEIGHTS_DO_NOT_SUM_TO_ONE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OfficialValuesCheckerTest {

  private static final String ISIN = "XS0000000013";
  private static final String OTHER_ISIN = "XS0000000021";
  private static final String VERSION_DATE = "2026-12-01";

  private final InstrumentReferenceRepository instruments =
      mock(InstrumentReferenceRepository.class);
  private final OfficialValuesChecker checker =
      new OfficialValuesChecker(
          new PositionLimitValues(mock(PositionLimitRepository.class), instruments),
          new FundLimitValues(mock(FundLimitRepository.class)),
          new ModelPortfolioValues(
              mock(ModelPortfolioAllocationRepository.class),
              instruments,
              new HardLimitGate(
                  new HardLimitsInForce(
                      mock(PositionLimitRepository.class),
                      mock(OfficialValuesCheckRepository.class)),
                  mock(ModelPortfolioAllocationRepository.class),
                  instruments,
                  Clock.systemUTC()),
              new InstrumentTradingSettings(instruments, mock(InstrumentTradingExceptions.class))));

  @BeforeEach
  void everyIsinIsAKnownInstrument() {
    given(instruments.findByIsin(anyString()))
        .willReturn(Optional.of(instrument(ISIN).instrumentType("ETF").build()));
  }

  @Test
  void aDocumentWithoutItsPrAndDecisionReferenceCannotBeApplied() {
    var outcome =
        checker.check(
            request(POSITION_LIMIT, null, " ", List.of(position(TUK75, ISIN, "10", "12"))));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(PR_MISSING), new Reason(DECISION_REFERENCE_MISSING));
  }

  @Test
  void aDocumentWithoutRowsCannotBeApplied() {
    assertThat(checker.check(request(FUND_LIMIT, List.of())).reasons())
        .containsExactly(new Reason(NO_ROWS));
  }

  @Test
  void aRowNamingAnUnknownFundOrAnUnreadableNumberIsUnreadableAndNothingIsCompared() {
    var unknownFund = position(TUK75, ISIN, "10", "12");
    unknownFund.put("fund", "XYZ");
    var notANumber = position(TUK75, OTHER_ISIN, "ten", "12");

    var outcome = checker.check(request(POSITION_LIMIT, List.of(unknownFund, notANumber)));

    assertThat(outcome.reasons())
        .containsExactly(
            new Reason(UNREADABLE_ROW, null, null, "row=1, field=fund"),
            new Reason(UNREADABLE_ROW, null, null, "row=2, field=softLimitPercent"));
    assertThat(outcome.differences()).isEmpty();
  }

  @Test
  void aMonitoringThresholdAtTheLimitCannotBeApplied() {
    var outcome =
        checker.check(request(POSITION_LIMIT, List.of(position(TUK75, ISIN, "12", "12"))));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(MONITORING_THRESHOLD_NOT_BELOW_LIMIT, TUK75, ISIN));
  }

  @Test
  void theSameIsinTwiceForOneFundIsAnOverlapThatCannotBeApplied() {
    var outcome =
        checker.check(
            request(
                POSITION_LIMIT,
                List.of(position(TUK75, ISIN, "10", "12"), position(TUK75, ISIN, "11", "12"))));

    assertThat(outcome.reasons()).containsExactly(new Reason(DUPLICATE_ROW, TUK75, ISIN));
  }

  @Test
  void rowsOfOneFundWithDifferentEffectiveDatesCannotBeApplied() {
    var later = position(TUK75, OTHER_ISIN, "10", "12");
    later.put("effectiveDate", "2026-12-02");

    var outcome =
        checker.check(request(POSITION_LIMIT, List.of(position(TUK75, ISIN, "10", "12"), later)));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(VERSION_DATES_DIFFER_WITHIN_FUND, TUK75, null));
  }

  @Test
  void anOptimalReserveNotAboveTheMinimumCannotBeApplied() {
    var outcome =
        checker.check(request(FUND_LIMIT, List.of(fundLimit(TKF100, "100000", "100000", "5000"))));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(OPTIMAL_RESERVE_NOT_ABOVE_MINIMUM, TKF100, null));
  }

  @Test
  void modelWeightsOffByMoreThanAThousandthOfTheWholeCannotBeApplied() {
    var outcome =
        checker.check(
            request(
                MODEL_PORTFOLIO,
                List.of(allocation(TUK75, ISIN, "60.00"), allocation(TUK75, OTHER_ISIN, "39.89"))));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(WEIGHTS_DO_NOT_SUM_TO_ONE, TUK75, null, "99.89"));
  }

  @Test
  void modelWeightsWithinTheTenThousandthOfTheWholeTradePrepAllowsCanBeApplied() {
    var outcome =
        checker.check(
            request(
                MODEL_PORTFOLIO,
                List.of(
                    allocation(TUK75, ISIN, "60.00"), allocation(TUK75, OTHER_ISIN, "39.995"))));

    assertThat(outcome.reasons()).isEmpty();
  }

  @Test
  void modelWeightsFurtherFromTheWholeThanTradePrepAllowsCannotBeAppliedThoughWithinRounding() {
    var outcome =
        checker.check(
            request(
                MODEL_PORTFOLIO,
                List.of(allocation(TUK75, ISIN, "60.00"), allocation(TUK75, OTHER_ISIN, "39.91"))));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(WEIGHTS_DO_NOT_SUM_TO_ONE, TUK75, null, "99.91"));
  }

  @Test
  void aDocumentThatCouldNotBeParsedIsUnparseableWithItsErrorInsteadOfHavingNoRows() {
    var outcome = checker.check(unparseable("table width differs"));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(UNPARSEABLE, null, null, "table width differs"));
    assertThat(outcome.differences()).isEmpty();
  }

  @Test
  void aLongParseErrorIsCutToAThousandCharacters() {
    var outcome = checker.check(unparseable("x".repeat(5000)));

    assertThat(outcome.reasons())
        .containsExactly(new Reason(UNPARSEABLE, null, null, "x".repeat(999) + "…"));
  }

  private static OfficialValuesCheckRequest unparseable(String error) {
    return new OfficialValuesCheckRequest(
        "knowledge/example.md",
        "0123456789abcdef0123456789abcdef01234567",
        "01.12.2026",
        LocalDate.parse(VERSION_DATE),
        "https://example.org/pull/1",
        "https://example.org/decision/1",
        POSITION_LIMIT,
        List.of(),
        error);
  }

  private static OfficialValuesCheckRequest request(
      OfficialValueKind kind, List<Map<String, String>> rows) {
    return request(kind, "https://example.org/pull/1", "https://example.org/decision/1", rows);
  }

  private static OfficialValuesCheckRequest request(
      OfficialValueKind kind,
      @Nullable String pr,
      @Nullable String protokoll,
      List<Map<String, String>> rows) {
    return new OfficialValuesCheckRequest(
        "knowledge/example.md",
        "0123456789abcdef0123456789abcdef01234567",
        "01.12.2026",
        LocalDate.parse(VERSION_DATE),
        pr,
        protokoll,
        kind,
        rows,
        null);
  }

  private static Map<String, String> position(
      TulevaFund fund, String isin, String soft, String hard) {
    return new HashMap<>(
        Map.of(
            "fund", fund.name(),
            "isin", isin,
            "effectiveDate", VERSION_DATE,
            "softLimitPercent", soft,
            "hardLimitPercent", hard));
  }

  private static Map<String, String> fundLimit(
      TulevaFund fund, String reserveSoft, String reserveHard, String minTransaction) {
    return Map.of(
        "fund", fund.name(),
        "effectiveDate", VERSION_DATE,
        "reserveSoft", reserveSoft,
        "reserveHard", reserveHard,
        "minTransaction", minTransaction);
  }

  private static Map<String, String> allocation(TulevaFund fund, String isin, String weight) {
    return Map.of(
        "fund", fund.name(), "isin", isin, "effectiveDate", VERSION_DATE, "weightPercent", weight);
  }
}
