package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.fees.ocf.RebateBasis.NET;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.AGREEMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Computed;
import ee.tuleva.onboarding.investment.fees.rate.ApplicableRate;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({UnderlyingFeeCapCheck.class, InvestmentParameterRepository.class})
class UnderlyingFeeCapCheckIT {

  private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
  private static final YearMonth APRIL_BEFORE_THE_JUNE_PROSPECTUS = YearMonth.of(2026, 4);

  @Autowired private UnderlyingFeeCapCheck check;
  @Autowired private JdbcClient jdbcClient;

  @MockitoBean private OperationsNotificationService notificationService;

  @Test
  void aPensionFundHoldingWithOngoingChargesAboveTheProspectusCapIsReported() {
    check.check(NOVEMBER, List.of(holding(TUK75, hold("1.0", "XX0000000001", "0.0026", "0.0026"))));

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
  void aHoldingWhoseRebateBringsItsNetOcfUnderTheCapIsStillReportedOnItsPublishedOcf() {
    check.check(NOVEMBER, List.of(holding(TUK75, hold("1.0", "XX0000000001", "0.0030", "0.0024"))));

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
  void aHoldingWhoseSeparatelyInvoicedFeeLiftsItsNetOcfAboveTheCapIsReportedOnItsNetOcf() {
    check.check(NOVEMBER, List.of(holding(TUK75, hold("1.0", "XX0000000001", "0.0024", "0.0026"))));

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
  void aPublishedOcfExactlyAtTheProspectusCapIsWithinItWhateverTheRebate() {
    check.check(
        NOVEMBER, List.of(holding(TUV100, hold("1.0", "XX0000000002", "0.0025", "0.0019"))));

    then(notificationService).should(never()).sendMessage(any(), any(), any());
  }

  @Test
  void
      aSupplementaryFundWhoseRebatesBringTheWeightedNetOcfUnderTheCapIsStillReportedOnThePublishedOcfs() {
    check.check(
        NOVEMBER,
        List.of(
            holding(
                TKF100,
                hold("0.5", "XX0000000003", "0.0018", "0.0012"),
                hold("0.4", "XX0000000004", "0.0016", "0.0010"))));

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
  void aSupplementaryFundWhoseHoldingsAreEachWithinTheirCapButAboveTheWeightedCapIsReported() {
    check.check(
        NOVEMBER,
        List.of(
            holding(
                TKF100,
                hold("0.5", "XX0000000003", "0.0020", "0.0020"),
                hold("0.4", "XX0000000004", "0.0012", "0.0012"))));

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
  void aSupplementaryFundWithinBothItsCapsIsNotReported() {
    check.check(
        NOVEMBER,
        List.of(
            holding(
                TKF100,
                hold("0.5", "XX0000000003", "0.0015", "0.0015"),
                hold("0.4", "XX0000000004", "0.0012", "0.0012"))));

    then(notificationService).should(never()).sendMessage(any(), any(), any());
  }

  @Test
  void aWithdrawnCapForTheUnderlyingFundsIsReportedAsNotChecked() {
    withdraw("UNDERLYING_FUND_ONGOING_CHARGES_CAP", "TUK75");

    check.check(NOVEMBER, List.of(holding(TUK75, hold("1.0", "XX0000000001", "0.0026", "0.0026"))));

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
  void aWithdrawnWeightedAverageCapLeavesTheSupplementaryFundCheckedHoldingByHolding() {
    withdraw("UNDERLYING_FUNDS_WEIGHTED_ONGOING_CHARGES_CAP", "TKF100");

    check.check(
        NOVEMBER,
        List.of(
            holding(
                TKF100,
                hold("0.5", "XX0000000003", "0.0020", "0.0020"),
                hold("0.4", "XX0000000004", "0.0012", "0.0012"))));

    then(notificationService).should(never()).sendMessage(any(), any(), any());
  }

  @Test
  void aSupplementaryFundIsCheckedAgainstTheCapsOfTheProspectusItLaunchedWith() {
    check.check(
        APRIL_BEFORE_THE_JUNE_PROSPECTUS,
        List.of(
            holding(
                TKF100,
                APRIL_BEFORE_THE_JUNE_PROSPECTUS,
                hold("0.5", "XX0000000003", "0.0020", "0.0020"),
                hold("0.4", "XX0000000004", "0.0012", "0.0012"))));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ UNDERLYING FUND FEE CAPS: month=2026-04
              TKF100 weighted average of the underlying funds: ongoing charges above the 0.15% prospectus cap
              Check the fund's fees and the model portfolio (sisekord 4 p 2.4.3.9).""",
            INVESTMENT, ERROR);
  }

  private void withdraw(String parameter, String fundCode) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter (effective_date, parameter_name, fund_code, numeric_value)
            VALUES (:effectiveDate, :name, :fundCode, NULL)
            """)
        .param("effectiveDate", NOVEMBER.atDay(1))
        .param("name", parameter)
        .param("fundCode", fundCode)
        .update();
  }

  private static OcfHolding hold(String weight, String isin, String publishedOcf, String netOcf) {
    return new OcfHolding(
        new BigDecimal(weight),
        new ApplicableRate(
            isin, 1L, 1L, new BigDecimal(publishedOcf), new BigDecimal(netOcf), AGREEMENT, null));
  }

  private static OcfRunOutcome holding(TulevaFund fund, OcfHolding... holdings) {
    return holding(fund, NOVEMBER, holdings);
  }

  private static OcfRunOutcome holding(TulevaFund fund, YearMonth month, OcfHolding... holdings) {
    return new Computed(
        fund,
        month,
        OcfSnapshot.computed(
            fund.getCode(),
            month.atDay(1),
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
        List.of(holdings),
        new KidComparison(PublishedPrecision.forANewKid(), null, null, false));
  }
}
