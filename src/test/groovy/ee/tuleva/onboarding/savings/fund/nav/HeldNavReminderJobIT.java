package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
class HeldNavReminderJobIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Instant TUESDAY_AT_09_30 = Instant.parse("2026-12-01T07:30:00Z");
  private static final Instant CHRISTMAS_EVE_AT_09_30 = Instant.parse("2026-12-24T07:30:00Z");
  private static final LocalDate ELEVENTH_WORKING_DAY_BEFORE_TODAY = LocalDate.of(2026, 11, 16);
  private static final LocalDate TENTH_WORKING_DAY_BEFORE_TODAY = LocalDate.of(2026, 11, 17);
  private static final LocalDate TUESDAY_BEFORE = LocalDate.of(2026, 11, 24);
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 11, 25);
  private static final LocalDate THURSDAY = LocalDate.of(2026, 11, 26);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 27);
  private static final LocalDate MONDAY_TODAYS_NAV_DATE = LocalDate.of(2026, 11, 30);

  @Autowired private NavReportRepository navReportRepository;
  @Autowired private NamedParameterJdbcTemplate jdbcTemplate;

  @MockitoBean private OperationsNotificationService notificationService;

  private NavReportFixture navReports;

  @BeforeEach
  void fixture() {
    navReports = new NavReportFixture(navReportRepository);
  }

  @Test
  void everyDateOfTheLast10WorkingDaysThatSebHasNoNavOf_isRemindedWithHowToReleaseIt() {
    navReports.calculation(TUK00, TENTH_WORKING_DAY_BEFORE_TODAY);
    navReports.sentToSeb(TUK75, WEDNESDAY);
    navReports.calculation(TUK75, THURSDAY);
    navReports.calculation(TUK75, FRIDAY);
    navReports.calculation(TKF100, FRIDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 NAV calculated on an earlier day but NOT sent to SEB.
            Until it reaches SEB, onboarding-service, R16, R45 and PEVA/RAVA use the fund's \
            older NAV that SEB has, except TKF100's website, issuing and redemptions (see under \
            TKF100 below).
            Either it is held for review (see its 🔴 HELD message in #nav-teated, and the \
            funds@tuleva.ee review email if one was sent), or the email to SEB failed. Check \
            #nav-teated for which.
            A release sends it either way (two approvers).
            fund=TKF100, navDate=2026-11-27
               The website still shows the previous NAV, and issuing and redemptions wait until \
            this one is released.
               agent-gateway nav_release (two ✅): fund=TKF100, navDate=2026-11-27
               Until agent-gateway has nav_release: GET /admin/nav/TKF100/2026-11-27 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TKF100/2026-11-27/release
            fund=TUK00, navDate=2026-11-17
               agent-gateway nav_release (two ✅): fund=TUK00, navDate=2026-11-17
               Until agent-gateway has nav_release: GET /admin/nav/TUK00/2026-11-17 shows the \
            values to approve; POST navPerUnit, aum and approvedBy to \
            /admin/nav/TUK00/2026-11-17/release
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
  void aPensionFundsHeldDate_isRemindedThatOnboardingServiceUsesTheOlderNav_withNoTkf100Line() {
    navReports.calculation(TUK75, FRIDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "\nUntil it reaches SEB, onboarding-service, R16, R45 and PEVA/RAVA use the fund's"
                    + " older NAV that SEB has.\n"),
            eq(SAVINGS));
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void
      aTkf100NavInIndexValuesThatSebDoesNotHave_isRemindedAsAlreadyUsedByTheWebsiteIssuingAndRedemptions() {
    navReports.calculation(TKF100, FRIDAY);
    publicNav(TKF100, FRIDAY, NavReportFixture.NAV_PER_UNIT, NavReportFixture.AUM);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "\nfund=TKF100, navDate=2026-11-27\n"
                    + "   The website, issuing and redemptions already use the NAV in index_values"
                    + " for this date, but SEB does not have it yet.\n"
                    + "   agent-gateway nav_release (two ✅): fund=TKF100, navDate=2026-11-27\n"),
            eq(SAVINGS));
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aTkf100DateWhoseIndexValuesHoldAnotherNav_isRemindedToCorrectItByHandBeforeTheRelease() {
    navReports.calculation(TKF100, FRIDAY);
    publicNav(TKF100, FRIDAY, "1.25000", NavReportFixture.AUM);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "\nfund=TKF100, navDate=2026-11-27\n"
                    + "   index_values holds another NAV for this date (publicNav=1.25000,"
                    + " publicAum=900000.00000): correct it by hand first, the release refuses"
                    + " while it differs.\n"
                    + "   agent-gateway nav_release (two ✅): fund=TKF100, navDate=2026-11-27\n"),
            eq(SAVINGS));
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aReleasedDate_isNoLongerReminded() {
    navReports.sentToSeb(TUK75, THURSDAY);
    var held = navReports.calculation(TUK75, FRIDAY);
    navReportRepository.markAsPublished(held);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aHeldDateIsStillReminded_afterSebHasReceivedTheFundsNextNav() {
    navReports.calculation(TUK75, TUESDAY_BEFORE);
    navReports.sentToSeb(TUK75, WEDNESDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService)
        .should()
        .sendMessage(contains("\nfund=TUK75, navDate=2026-11-24\n"), eq(SAVINGS));
    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aHeldDateIsNoLongerReminded_after10WorkingDays_soAnAbandonedOneStopsByItself() {
    navReports.calculation(TUK75, ELEVENTH_WORKING_DAY_BEFORE_TODAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void todaysNavDate_isLeftToTheSelfHealRunsThatRepeatItsOwnHeldMessageUntil17_45() {
    navReports.sentToSeb(TUK75, FRIDAY);
    navReports.calculation(TUK75, MONDAY_TODAYS_NAV_DATE);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void anUnreleasedRevision_isNotReminded_sinceSebHasANavForItsDate() {
    navReports.sentToSeb(TUK75, FRIDAY);
    navReports.calculation(TUK75, FRIDAY);

    jobAt(TUESDAY_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void onAPublicHoliday_nothingIsReminded() {
    navReports.sentToSeb(TUK75, LocalDate.of(2026, 12, 21));
    navReports.calculation(TUK75, LocalDate.of(2026, 12, 22));

    jobAt(CHRISTMAS_EVE_AT_09_30).remindOfHeldNavs();

    then(notificationService).shouldHaveNoInteractions();
  }

  private void publicNav(TulevaFund fund, LocalDate navDate, String navPerUnit, String aum) {
    var fundValues = fundValues(Clock.fixed(TUESDAY_AT_09_30, TALLINN));
    var at = TUESDAY_AT_09_30;
    fundValues.save(
        new FundValue(fund.getIsin(), navDate, new BigDecimal(navPerUnit), "TULEVA", at));
    fundValues.save(new FundValue(fund.getAumKey(), navDate, new BigDecimal(aum), "TULEVA", at));
  }

  private JdbcFundValueRepository fundValues(Clock clock) {
    return new JdbcFundValueRepository(jdbcTemplate, clock);
  }

  private HeldNavReminderJob jobAt(Instant now) {
    var clock = Clock.fixed(now, TALLINN);
    var fundValues = fundValues(clock);
    return new HeldNavReminderJob(
        navReportRepository,
        new SavingsFundPublicNav(fundValues, fundValues),
        notificationService,
        new PublicHolidays(),
        clock);
  }
}
