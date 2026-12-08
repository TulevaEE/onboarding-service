package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.UNDERLYING_FUND_ONGOING_CHARGES_CAP;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.AGREEMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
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
  void aFundWhoseCalculationFailedIsLeftToTheOcfDigest() {
    check.check(NOVEMBER, List.of(new Failed(TUK75, NOVEMBER, "no rate for XX0000000001")));

    then(parameters).shouldHaveNoInteractions();
    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aFundWithNoCapStoredIsNotChecked() {
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUND_ONGOING_CHARGES_CAP, TUK75, MONTH_END))
        .willReturn(Optional.empty());
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP, TUK75, MONTH_END))
        .willReturn(Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0100")));

    then(notificationService).should(never()).sendMessage(any(), any(), any());
  }

  @Test
  void aFundWhoseCapsCannotBeReadSaysSoAndTheOtherFundsAreStillChecked() {
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUND_ONGOING_CHARGES_CAP, TUK75, MONTH_END))
        .willThrow(new IllegalStateException("database unavailable"));
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUND_ONGOING_CHARGES_CAP, TUK00, MONTH_END))
        .willReturn(Optional.of(new BigDecimal("0.0025")));
    given(
            parameters.findLatestValueIfPresent(
                UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP, TUK00, MONTH_END))
        .willReturn(Optional.empty());

    check.check(NOVEMBER, List.of(holding(TUK75, "0.0010"), holding(TUK00, "0.0026")));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-11
              TUK75: the prospectus caps could not be read, so the fund was not checked; see the logs
              TUK00 XX0000000001: net ongoing charges above the 0.25% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  private static OcfRunOutcome holding(TulevaFund fund, String netOcf) {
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
            RebateBasis.NET,
            ZERO,
            ZERO,
            true,
            null,
            new OcfAudit(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null)),
        List.of(),
        List.of(
            new OcfHolding(
                BigDecimal.ONE,
                new ApplicableRate(
                    "XX0000000001",
                    1L,
                    1L,
                    new BigDecimal("0.0030"),
                    new BigDecimal(netOcf),
                    AGREEMENT,
                    null))),
        new KidComparison(PublishedPrecision.forANewKid(), null, null, false));
  }
}
