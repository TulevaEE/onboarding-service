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
class NavAlertJobIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Instant MONDAY_AT_11_06 = Instant.parse("2026-11-23T09:06:00Z");
  private static final Instant MONDAY_AT_11_35 = Instant.parse("2026-11-23T09:35:00Z");
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 20);

  @Autowired private NavReportRepository navReportRepository;

  @MockitoBean private OperationsNotificationService notificationService;

  @Test
  void aNavHeldForReview_firesTheHeldAlertThatSaysToReleaseIt() {
    calculation(TUK75, FRIDAY);
    sentToSeb(TUK00, FRIDAY);

    jobAt(MONDAY_AT_11_06).alertPillar2IfMissing();

    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 NAV HELD for review, NOT sent to SEB: funds=[TUK75], checkedAt=11:06 Tallinn. \
            Release it to send it to SEB:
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
    sentToSeb(TUK00, FRIDAY);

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
  void aHeldNavAndOneNotCalculated_fireOneAlertEach() {
    calculation(TUK75, FRIDAY);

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
            startsWith("🔴 NAV HELD for review, NOT sent to SEB: funds=[TUK75]"),
            eq(INVESTMENT),
            eq(ERROR));
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aHeldNavPastItsDeadline_escalatesAsHeldAndSaysToReleaseIt() {
    calculation(TUK75, FRIDAY);
    sentToSeb(TUK00, FRIDAY);

    jobAt(MONDAY_AT_11_35).escalatePillar2IfStillMissing();

    then(notificationService)
        .should()
        .sendMessage(
            """
            URGENT: NAV HELD for review past the deadline 11:30 Tallinn, NOT sent to SEB: \
            funds=[TUK75]. Release it to send it to SEB:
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
    sentToSeb(TUK00, FRIDAY);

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
    var held = calculation(TUK75, FRIDAY);
    sentToSeb(TUK00, FRIDAY);
    navReportRepository.markAsPublished(held);

    jobAt(MONDAY_AT_11_06).alertPillar2IfMissing();
    jobAt(MONDAY_AT_11_35).escalatePillar2IfStillMissing();

    then(notificationService).should(never()).sendMessage(anyString(), any(), any());
  }

  private NavAlertJob jobAt(Instant now) {
    return new NavAlertJob(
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
