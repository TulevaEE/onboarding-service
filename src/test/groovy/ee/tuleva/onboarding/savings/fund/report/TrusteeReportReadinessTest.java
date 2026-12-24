package ee.tuleva.onboarding.savings.fund.report;

import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RESERVED;
import static ee.tuleva.onboarding.savings.SavingFundPaymentFixture.aPayment;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TrusteeReportReadinessTest {

  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 11, 27);
  private static final LocalDate DEALING_DAY = LocalDate.of(2026, 11, 26);
  private static final Instant DEALING_DAY_CUTOFF = Instant.parse("2026-11-26T14:00:00Z");

  @Mock private FundValueQueries fundValueQueries;
  @Mock private SavingFundPaymentRepository paymentRepository;
  @Mock private RedemptionRequestRepository redemptionRequestRepository;

  private TrusteeReportReadiness readiness;

  @BeforeEach
  void setUp() {
    readiness =
        new TrusteeReportReadiness(
            fundValueQueries, paymentRepository, redemptionRequestRepository, new PublicHolidays());
  }

  @Test
  void isReady_onceTheDealingDaysNavIsPublicAndItsIssuingAndRedemptionsAreDone() {
    givenThePublicNavOfTheDealingDay();
    given(paymentRepository.findPaymentsWithStatus(RESERVED))
        .willReturn(List.of(aPayment().receivedBefore(DEALING_DAY_CUTOFF.plusSeconds(1)).build()));
    given(redemptionRequestRepository.findAcceptedBefore(VERIFIED, DEALING_DAY_CUTOFF))
        .willReturn(List.of());

    assertThat(readiness.whatIsMissing(REPORT_DATE)).isEmpty();
  }

  @Test
  void waits_whileTheDealingDaysNavIsNotPublic() {
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), DEALING_DAY))
        .willReturn(Optional.empty());

    assertThat(readiness.whatIsMissing(REPORT_DATE))
        .hasValue("the TKF100 NAV of 2026-11-26 is not in index_values");
  }

  @Test
  void waits_whilePaymentsFromBeforeTheCutoffAreNotIssued() {
    givenThePublicNavOfTheDealingDay();
    given(paymentRepository.findPaymentsWithStatus(RESERVED))
        .willReturn(
            List.of(
                aPayment().receivedBefore(DEALING_DAY_CUTOFF.minusSeconds(60)).build(),
                aPayment().receivedBefore(DEALING_DAY_CUTOFF.minusSeconds(3600)).build()));

    assertThat(readiness.whatIsMissing(REPORT_DATE))
        .hasValue("2 payment(s) from before the 2026-11-26 cutoff not issued yet");
  }

  @Test
  void waits_whileRedemptionsFromBeforeTheCutoffAreNotPriced() {
    givenThePublicNavOfTheDealingDay();
    given(paymentRepository.findPaymentsWithStatus(RESERVED)).willReturn(List.of());
    given(redemptionRequestRepository.findAcceptedBefore(VERIFIED, DEALING_DAY_CUTOFF))
        .willReturn(
            List.of(redemptionRequestFixture().id(UUID.randomUUID()).status(VERIFIED).build()));

    assertThat(readiness.whatIsMissing(REPORT_DATE))
        .hasValue("1 redemption(s) from before the 2026-11-26 cutoff not priced yet");
  }

  private void givenThePublicNavOfTheDealingDay() {
    given(fundValueQueries.getValueForDate(TKF100.getIsin(), DEALING_DAY))
        .willReturn(
            Optional.of(
                new FundValue(
                    TKF100.getIsin(),
                    DEALING_DAY,
                    new BigDecimal("1.4066"),
                    "TULEVA",
                    Instant.parse("2026-11-27T13:20:00Z"))));
  }
}
