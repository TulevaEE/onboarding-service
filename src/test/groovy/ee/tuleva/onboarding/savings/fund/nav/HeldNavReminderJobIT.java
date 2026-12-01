package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
class HeldNavReminderJobIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Instant TUESDAY_AT_09_30 = Instant.parse("2026-12-01T07:30:00Z");
  private static final Instant CHRISTMAS_EVE_AT_09_30 = Instant.parse("2026-12-24T07:30:00Z");
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 11, 25);
  private static final LocalDate THURSDAY = LocalDate.of(2026, 11, 26);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 27);
  private static final LocalDate MONDAY_TODAYS_NAV_DATE = LocalDate.of(2026, 11, 30);

  @Autowired private NavReportRepository navReportRepository;

  @MockitoBean private OperationsNotificationService notificationService;

  @Test
  void everyDateHeldOnAnEarlierDayNewerThanTheNavSebHas_isRemindedWithHowToReleaseIt() {
    sentToSeb(TUK75, WEDNESDAY);
    calculation(TUK75, THURSDAY);
    calculation(TUK75, FRIDAY);
    calculation(TKF100, FRIDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 NAV still HELD for review — NOT sent to SEB. Its HELD message stopped repeating \
            at 17:45 on its own day.
            Until it is released, onboarding-service, R16, R45 and PEVA/RAVA use the fund's \
            older NAV that SEB has.
            Verify it in its "NAV arvutamine ..." email (funds@tuleva.ee), then release it. \
            The release sends the report to SEB; do not forward the email by hand.
            fund=TKF100, navDate=2026-11-27
               agent-gateway nav_release (two ✅): fund=TKF100, navDate=2026-11-27
               Until agent-gateway has nav_release: GET /admin/nav/TKF100/2026-11-27 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TKF100/2026-11-27/release
            fund=TUK75, navDate=2026-11-26
               agent-gateway nav_release (two ✅): fund=TUK75, navDate=2026-11-26
               Until agent-gateway has nav_release: GET /admin/nav/TUK75/2026-11-26 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TUK75/2026-11-26/release
            fund=TUK75, navDate=2026-11-27
               agent-gateway nav_release (two ✅): fund=TUK75, navDate=2026-11-27
               Until agent-gateway has nav_release: GET /admin/nav/TUK75/2026-11-27 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TUK75/2026-11-27/release""",
            SAVINGS);
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aReleasedDate_clearsTheReminder() {
    sentToSeb(TUK75, THURSDAY);
    var held = calculation(TUK75, FRIDAY);
    navReportRepository.markAsPublished(held);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void
      aHeldDateIsNotReminded_onceSebHasALaterNavOfTheFund_sinceNoReaderUsesItAndNoRecalculationReplacesIt() {
    calculation(TUK75, THURSDAY);
    sentToSeb(TUK75, FRIDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void todaysNavDate_isLeftToTheSelfHealRunsThatRepeatItsOwnHeldMessageUntil17_45() {
    sentToSeb(TUK75, FRIDAY);
    calculation(TUK75, MONDAY_TODAYS_NAV_DATE);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void anUnreleasedRevision_isNotReminded_sinceSebHasANavForItsDate() {
    sentToSeb(TUK75, FRIDAY);
    calculation(TUK75, FRIDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void onAPublicHoliday_nothingIsReminded() {
    sentToSeb(TUK75, LocalDate.of(2026, 12, 21));
    calculation(TUK75, LocalDate.of(2026, 12, 22));

    jobAt(CHRISTMAS_EVE_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  private HeldNavReminderJob jobAt(Instant now) {
    return new HeldNavReminderJob(
        navReportRepository, notificationService, new PublicHolidays(), Clock.fixed(now, TALLINN));
  }

  private void sentToSeb(TulevaFund fund, LocalDate navDate) {
    navReportRepository.markAsPublished(calculation(fund, navDate));
  }

  private UUID calculation(TulevaFund fund, LocalDate navDate) {
    var calculationId = UUID.randomUUID();
    navReportRepository.saveAll(
        List.of(
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(fund.getCode())
                .accountType("NAV")
                .accountName("Net Asset Value")
                .quantity(BigDecimal.ONE)
                .marketPrice(new BigDecimal("1.20000"))
                .marketValue(new BigDecimal("1.20000"))
                .calculationId(calculationId)
                .build()));
    return calculationId;
  }
}
