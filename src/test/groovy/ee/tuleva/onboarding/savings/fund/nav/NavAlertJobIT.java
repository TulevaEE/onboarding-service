package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
class NavAlertJobIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Instant MONDAY_AT_11_06 = Instant.parse("2026-11-23T09:06:00Z");
  private static final Instant MONDAY_AT_11_35 = Instant.parse("2026-11-23T09:35:00Z");
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 20);

  @Autowired private NavReportRepository navReportRepository;

  @MockitoBean private OperationsNotificationService notificationService;

  private NavReportFixture navReports;

  @BeforeEach
  void fixture() {
    navReports = new NavReportFixture(navReportRepository);
  }

  @Test
  void aNavCalculatedButNotSent_firesTheNotSentAlertThatSaysHowToReleaseIt() {
    navReports.calculation(TUK75, FRIDAY);
    navReports.sentToSeb(TUK00, FRIDAY);

    jobAt(MONDAY_AT_11_06).alertPillar2IfMissing();

    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 NAV calculated but NOT sent to SEB: funds=[TUK75], checkedAt=11:06 Tallinn.
            Either it is held for review (see the 🔴 HELD message in #nav-teated, and the \
            funds@tuleva.ee review email if one was sent), or the email to SEB failed or is still \
            being sent. Check #nav-teated for which.
            A release sends it either way (two approvers). Until 17:45 a recalculation that \
            passes the check also sends it.
               agent-gateway nav_release (two ✅): fund=TUK75, navDate=2026-11-20
               Until agent-gateway has nav_release: GET /admin/nav/TUK75/2026-11-20 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TUK75/2026-11-20/release""",
            INVESTMENT,
            ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aNavNotCalculated_firesTheMissingAlertThatWaitsForTheRetries() {
    navReports.sentToSeb(TUK00, FRIDAY);

    jobAt(MONDAY_AT_11_06).alertPillar2IfMissing();

    then(notificationService)
        .should()
        .sendMessage(
            "NAV publish still missing: funds=[TUK75], cronFireTime=11:00, checkedAt=11:06,"
                + " autoRetriesContinueUntil=17:45 Tallinn",
            INVESTMENT,
            ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aNavNotSentAndOneNotCalculated_fireOneAlertEach() {
    navReports.calculation(TUK75, FRIDAY);

    jobAt(MONDAY_AT_11_06).alertPillar2IfMissing();

    then(notificationService)
        .should()
        .sendMessage(
            "NAV publish still missing: funds=[TUK00], cronFireTime=11:00, checkedAt=11:06,"
                + " autoRetriesContinueUntil=17:45 Tallinn",
            INVESTMENT,
            ERROR);
    then(notificationService)
        .should()
        .sendMessage(
            startsWith("🔴 NAV calculated but NOT sent to SEB: funds=[TUK75],"),
            eq(INVESTMENT),
            eq(ERROR));
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aNavNotSentPastItsDeadline_escalatesAsNotSentAndSaysHowToReleaseIt() {
    navReports.calculation(TUK75, FRIDAY);
    navReports.sentToSeb(TUK00, FRIDAY);

    jobAt(MONDAY_AT_11_35).escalatePillar2IfStillMissing();

    then(notificationService)
        .should()
        .sendMessage(
            """
            URGENT: NAV calculated but NOT sent to SEB, deadline was 11:30 Tallinn: \
            funds=[TUK75].
            Either it is held for review (see the 🔴 HELD message in #nav-teated, and the \
            funds@tuleva.ee review email if one was sent), or the email to SEB failed or is still \
            being sent. Check #nav-teated for which.
            A release sends it either way (two approvers). Until 17:45 a recalculation that \
            passes the check also sends it.
               agent-gateway nav_release (two ✅): fund=TUK75, navDate=2026-11-20
               Until agent-gateway has nav_release: GET /admin/nav/TUK75/2026-11-20 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TUK75/2026-11-20/release""",
            INVESTMENT,
            ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aNavNotCalculatedPastItsDeadline_escalatesAsMissingUntilTheRetriesEnd() {
    navReports.sentToSeb(TUK00, FRIDAY);

    jobAt(MONDAY_AT_11_35).escalatePillar2IfStillMissing();

    then(notificationService)
        .should()
        .sendMessage(
            "URGENT: NAV still missing, deadline was 11:30 Tallinn: funds=[TUK75],"
                + " autoRetriesContinueUntil=17:45 Tallinn",
            INVESTMENT,
            ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aReleasedNav_clearsBothAlerts() {
    var held = navReports.calculation(TUK75, FRIDAY);
    navReports.sentToSeb(TUK00, FRIDAY);
    navReportRepository.markAsPublished(held);

    jobAt(MONDAY_AT_11_06).alertPillar2IfMissing();
    jobAt(MONDAY_AT_11_35).escalatePillar2IfStillMissing();

    then(notificationService).should(never()).sendMessage(anyString(), any(), any());
  }

  private NavAlertJob jobAt(Instant now) {
    return new NavAlertJob(
        navReportRepository, notificationService, new PublicHolidays(), Clock.fixed(now, TALLINN));
  }
}
