package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUND_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.fees.ocf.OcfGap.MONTH_END_NAV_NOT_PUBLISHED;
import static ee.tuleva.onboarding.investment.fees.ocf.RebateBasis.NET;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.AGREEMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Computed;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Failed;
import ee.tuleva.onboarding.investment.fees.rate.ApplicableRate;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UnderlyingFeeCapCheckTest {

  private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
  private static final LocalDate MONTH_END = NOVEMBER.atEndOfMonth();

  @Mock private InvestmentParameterRepository parameters;
  @Mock private OperationsNotificationService notificationService;

  @InjectMocks private UnderlyingFeeCapCheck check;

  @Test
  void aFundWhoseOcfCalculationFailedIsLeftToTheOcfDigestWhichAlreadyReportsIt() {
    check.check(NOVEMBER, List.of(new Failed(TUK75, NOVEMBER, "no rate for XX0000000001")));

    then(parameters).shouldHaveNoInteractions();
    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aWeightedAverageCapIsStillCheckedWhenTheCapForTheUnderlyingFundsIsMissing() {
    givenCaps(TKF100, Optional.empty(), Optional.of(new BigDecimal("0.0015")));

    check.check(NOVEMBER, List.of(holding(TKF100, "0.0020")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TKF100: prospectus caps not checked, no cap for its underlying funds is stored
              TKF100 weighted average of the underlying funds: ongoing charges above the 0.15% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void aFundWithCapsButNoWeighedHoldingsIsReportedAsNotChecked() {
    givenCaps(TKF100, Optional.of(new BigDecimal("0.0035")), Optional.of(new BigDecimal("0.0015")));

    check.check(NOVEMBER, List.of(holding(TKF100, List.of())));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TKF100: prospectus caps not checked, no holdings were weighed for the month
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT,
            ERROR);
  }

  @Test
  void aFundWithNoCapForItsUnderlyingFundsIsReportedAsNotChecked() {
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUND_ONGOING_CHARGES_CAP, TUK75, MONTH_END))
        .willReturn(Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0100")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75: prospectus caps not checked, no cap for its underlying funds is stored
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT,
            ERROR);
  }

  @Test
  void aFundWithoutAWeightedAverageCapIsCheckedOnlyHoldingByHolding() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.0025")), Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0025")));

    then(notificationService).should(never()).sendMessage(any(), any(), any());
  }

  @Test
  void aFundWhoseCapsCannotBeReadSaysSoAndTheOtherFundsAreStillChecked() {
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUND_ONGOING_CHARGES_CAP, TUK75, MONTH_END))
        .willThrow(new IllegalStateException("database unavailable"));
    givenCaps(TUK00, Optional.of(new BigDecimal("0.0025")), Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0010"), holding(TUK00, "0.0026")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75: prospectus caps not checked, the check failed; see the logs
              TUK00 XX0000000001: ongoing charges above the 0.25% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void aCapWithMoreDecimalsIsPrintedAsStoredNotRounded() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.00125")), Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.00126")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75 XX0000000001: ongoing charges above the 0.125% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void holdingsFromAnEarlierNavAreCheckedAndTheMissingMonthEndNavIsNamed() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.0025")), Optional.empty());

    check.check(NOVEMBER, List.of(holdingWithoutTheMonthEndNav(TUK75, "0.0026")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75 XX0000000001: ongoing charges above the 0.25% prospectus cap
              TUK75: prospectus caps checked only against an earlier NAV's holdings; the month-end NAV is not published
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void aHoldingIsCheckedOnItsPublishedOcfWhenARebateBringsItsNetOcfUnderTheCap() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.0025")), Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0030", "0.0024")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75 XX0000000001: ongoing charges above the 0.25% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void aHoldingIsCheckedOnItsNetOcfWhenASeparatelyInvoicedFeeLiftsItAboveThePublishedOcf() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.0025")), Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0024", "0.0026")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75 XX0000000001: ongoing charges above the 0.25% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void aHoldingWhosePublishedAndNetOcfAreBothWithinTheCapIsNotReported() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.0025")), Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0025", "0.0019")));

    then(notificationService).should(never()).sendMessage(any(), any(), any());
  }

  @Test
  void theWeightedAverageWeighsEachHoldingsHigherOfItsPublishedAndNetOcf() {
    givenCaps(TKF100, Optional.of(new BigDecimal("0.0035")), Optional.of(new BigDecimal("0.0015")));

    check.check(
        NOVEMBER,
        List.of(
            holding(
                TKF100,
                List.of(
                    heldAt("0.5", "XX0000000001", "0.0020", "0.0010"),
                    heldAt("0.5", "XX0000000002", "0.0010", "0.0014")))));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TKF100 weighted average of the underlying funds: ongoing charges above the 0.15% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  @Test
  void aSlackFailureDoesNotFailTheOcfRun() {
    givenCaps(TUK75, Optional.of(new BigDecimal("0.0025")), Optional.empty());
    willThrow(new IllegalStateException("Slack unavailable"))
        .given(notificationService)
        .sendMessage(any(), any(), any());

    assertThatCode(() -> check.check(NOVEMBER, List.of(holding(TUK75, "0.0026"))))
        .doesNotThrowAnyException();
  }

  private void givenCaps(
      TulevaFund fund, Optional<BigDecimal> perFund, Optional<BigDecimal> weighted) {
    given(parameters.findLatestValueIfPresent(UNDERLYING_FUND_ONGOING_CHARGES_CAP, fund, MONTH_END))
        .willReturn(perFund);
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP, fund, MONTH_END))
        .willReturn(weighted);
  }

  private static OcfRunOutcome holding(TulevaFund fund, String ongoingCharges) {
    return holding(fund, ongoingCharges, ongoingCharges);
  }

  private static OcfRunOutcome holding(TulevaFund fund, String publishedOcf, String netOcf) {
    return holding(fund, List.of(heldAt("1", "XX0000000001", publishedOcf, netOcf)));
  }

  private static OcfHolding heldAt(String weight, String isin, String publishedOcf, String netOcf) {
    return new OcfHolding(
        new BigDecimal(weight),
        new ApplicableRate(
            isin, 1L, 1L, new BigDecimal(publishedOcf), new BigDecimal(netOcf), AGREEMENT, null));
  }

  private static OcfRunOutcome holdingWithoutTheMonthEndNav(
      TulevaFund fund, String ongoingCharges) {
    var computed = (Computed) holding(fund, ongoingCharges);
    return new Computed(
        computed.fund(),
        computed.month(),
        computed.snapshot(),
        List.of(MONTH_END_NAV_NOT_PUBLISHED),
        computed.holdings(),
        computed.kid());
  }

  private static OcfRunOutcome holding(TulevaFund fund, List<OcfHolding> holdings) {
    return new Computed(
        fund,
        NOVEMBER,
        OcfSnapshot.computed(
            fund.getCode(),
            NOVEMBER.atDay(1),
            ZERO,
            ZERO,
            ZERO,
            ZERO,
            NET,
            ZERO,
            ZERO,
            ZERO,
            true,
            null,
            new OcfAudit(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null)),
        List.of(),
        holdings,
        new KidComparison(PublishedPrecision.forANewKid(), null, null, false));
  }
}
