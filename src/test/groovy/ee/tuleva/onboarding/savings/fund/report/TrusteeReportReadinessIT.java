package ee.tuleva.onboarding.savings.fund.report;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUserNonMember;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RECEIVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RESERVED;
import static ee.tuleva.onboarding.savings.SavingFundPaymentFixture.aPayment;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.time.temporal.ChronoUnit.MINUTES;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestRepository;
import ee.tuleva.onboarding.time.ClockConfig;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({
  TrusteeReportReadiness.class,
  SavingFundPaymentRepository.class,
  JdbcFundValueRepository.class,
  PublicHolidays.class,
  ClockConfig.class
})
class TrusteeReportReadinessIT {

  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 11, 27);
  private static final LocalDate DEALING_DAY = LocalDate.of(2026, 11, 26);
  private static final Instant DEALING_DAY_CUTOFF = Instant.parse("2026-11-26T14:00:00Z");

  @Autowired private TrusteeReportReadiness readiness;
  @Autowired private SavingFundPaymentRepository payments;
  @Autowired private RedemptionRequestRepository redemptions;
  @Autowired private JdbcFundValueRepository fundValues;
  @Autowired private TestEntityManager entityManager;

  private Long userId;

  @BeforeEach
  void persistUser() {
    var user =
        sampleUserNonMember().id(null).email("trustee-report-readiness-it@tuleva.ee").build();
    userId = entityManager.persistFlushFind(user).getId();
  }

  @Test
  void isReady_onceTheDealingDaysNavIsInIndexValues_andOnlyOrdersFromAfterTheCutoffAreLeft() {
    publicNavOfTheDealingDay();
    reservedPaymentReceivedBefore(DEALING_DAY_CUTOFF.plus(1, MINUTES));
    verifiedRedemptionRequestedAt(DEALING_DAY_CUTOFF.plus(1, MINUTES));

    assertThat(readiness.whatIsMissing(REPORT_DATE)).isEmpty();
  }

  @Test
  void waits_whileTheDealingDaysTkf100NavIsNotInIndexValues() {
    assertThat(readiness.whatIsMissing(REPORT_DATE))
        .contains("the TKF100 NAV of 2026-11-26 is not in index_values");
  }

  @Test
  void waits_whileAReservedPaymentFromBeforeTheCutoffIsNotIssued() {
    publicNavOfTheDealingDay();
    reservedPaymentReceivedBefore(DEALING_DAY_CUTOFF.minus(1, MINUTES));

    assertThat(readiness.whatIsMissing(REPORT_DATE))
        .contains("1 payment(s) from before the 2026-11-26 cutoff not issued yet");
  }

  @Test
  void doesNotWait_forAPaymentFromBeforeTheCutoffThatIsNotYetReserved() {
    publicNavOfTheDealingDay();
    payment(DEALING_DAY_CUTOFF.minus(1, MINUTES), List.of(RECEIVED));

    assertThat(readiness.whatIsMissing(REPORT_DATE)).isEmpty();
  }

  @Test
  void waits_whileAVerifiedRedemptionFromBeforeTheCutoffIsNotPriced() {
    publicNavOfTheDealingDay();
    verifiedRedemptionRequestedAt(DEALING_DAY_CUTOFF.minus(1, MINUTES));

    assertThat(readiness.whatIsMissing(REPORT_DATE))
        .contains("1 redemption(s) from before the 2026-11-26 cutoff not priced yet");
  }

  private void publicNavOfTheDealingDay() {
    fundValues.save(
        new FundValue(
            TKF100.getIsin(),
            DEALING_DAY,
            new BigDecimal("1.40660"),
            "TULEVA",
            DEALING_DAY_CUTOFF.plus(20, MINUTES)));
  }

  private void reservedPaymentReceivedBefore(Instant receivedBefore) {
    payment(receivedBefore, List.of(RECEIVED, SavingFundPayment.Status.VERIFIED, RESERVED));
  }

  private void payment(Instant receivedBefore, List<SavingFundPayment.Status> statuses) {
    var id = payments.savePaymentData(aPayment().receivedBefore(receivedBefore).build());
    statuses.forEach(status -> payments.changeStatus(id, status));
  }

  private void verifiedRedemptionRequestedAt(Instant requestedAt) {
    redemptions.save(
        redemptionRequestFixture()
            .userId(userId)
            .status(VERIFIED)
            .requestedAt(requestedAt)
            .build());
  }
}
