package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.DATA_VALID;
import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.DONE;
import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PevaRavaFlowRecalcJobTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate EXECUTION = LocalDate.of(2027, 1, 4);
  private static final LocalDate WARNING_DAY = LocalDate.of(2026, 12, 18);
  private static final LocalDate NOTICE_DAY = LocalDate.of(2026, 12, 21);
  private static final LocalDate AFTER_NOTICE_DAY = LocalDate.of(2026, 12, 22);
  private static final LocalDate DEADLINE = LocalDate.of(2026, 12, 31);
  private static final LocalDate RAVA_DAY = LocalDate.of(2027, 1, 5);
  private static final PevaRavaReportUploads FRESH =
      new PevaRavaReportUploads(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 16));
  private static final PevaRavaReportUploads R21_MISSING =
      new PevaRavaReportUploads(LocalDate.of(2026, 12, 16), null);

  private final PevaRavaPeriodService periodService = mock(PevaRavaPeriodService.class);
  private final PevaRavaFlowService flowService = mock(PevaRavaFlowService.class);
  private final PevaRavaCycleRepository cycleRepository = mock(PevaRavaCycleRepository.class);
  private final OperationsNotificationService notificationService =
      mock(OperationsNotificationService.class);
  private final PublicHolidays publicHolidays = new PublicHolidays();
  private final PevaRavaLimitCalendar calendar = new PevaRavaLimitCalendar(publicHolidays);
  private final PevaRavaLimitNotices notices =
      new PevaRavaLimitNotices(periodService, calendar, cycleRepository, flowService);

  @Test
  void postsNothingOnADayOff() {
    jobOn(LocalDate.of(2026, 12, 19)).run();

    verifyNoInteractions(periodService, flowService, notificationService);
  }

  @Test
  void postsNothingBeforeTheWarningDay() {
    givenTheJanuaryCycle(DATA_VALID, R21_MISSING);

    jobOn(LocalDate.of(2026, 12, 17)).run();

    verifyNoInteractions(notificationService);
  }

  @Test
  void warningDay_flagsAReportThatIsMissingOrTooOld() {
    givenTheJanuaryCycle(DATA_VALID, R21_MISSING);

    jobOn(WARNING_DAY).run();

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).staleReportsMessage(), INVESTMENT, WARNING);
  }

  @Test
  void warningDay_postsNothingWhenBothReportsAreFresh() {
    givenTheJanuaryCycle(DATA_VALID, FRESH);

    jobOn(WARNING_DAY).run();

    verifyNoInteractions(notificationService);
  }

  @Test
  void noticeDay_postsTheLimitsWhenBothReportsAreFresh() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(NOTICE_DAY)).willReturn(bothFundsFlows());

    jobOn(NOTICE_DAY).run();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, bothFundsLimits())
                .limitsMessage(),
            INVESTMENT,
            INFO);
  }

  @Test
  void noticeDay_flagsTheReportsInsteadWhenOneIsMissing() {
    givenTheJanuaryCycle(ACTIVE, R21_MISSING);

    jobOn(NOTICE_DAY).run();

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).staleReportsMessage(), INVESTMENT, WARNING);
    verifyNoInteractions(flowService);
  }

  @Test
  void afterTheNoticeDay_repeatsTheFlagUntilFreshReportsAreUploaded() {
    givenTheJanuaryCycle(ACTIVE, R21_MISSING);

    jobOn(AFTER_NOTICE_DAY).run();

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).staleReportsMessage(), INVESTMENT, WARNING);
  }

  @Test
  void afterTheNoticeDay_postsNothingOnceTheReportsAreFresh() {
    givenTheJanuaryCycle(ACTIVE, FRESH);

    jobOn(AFTER_NOTICE_DAY).run();

    verifyNoInteractions(notificationService, flowService);
  }

  @Test
  void executionDay_saysWhatIsPaidTodayAndRepeatsTheLimits() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(EXECUTION)).willReturn(bothFundsFlows());

    jobOn(EXECUTION).run();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, bothFundsLimits())
                .executionDayMessage(),
            INVESTMENT,
            INFO);
  }

  @Test
  void deadlineDay_postsTheLimitsAgainSoAMissedNoticeDayIsCaught() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(DEADLINE)).willReturn(bothFundsFlows());

    jobOn(DEADLINE).run();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, bothFundsLimits())
                .limitsMessage(),
            INVESTMENT,
            INFO);
  }

  @Test
  void deadlineDay_flagsTheReportsWhenOneIsStillMissing() {
    givenTheJanuaryCycle(ACTIVE, R21_MISSING);

    jobOn(DEADLINE).run();

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).staleReportsMessage(), INVESTMENT, WARNING);
  }

  @Test
  void executionDay_withAReportMissing_warnsWithoutFiguresAndSaysWhy() {
    givenTheJanuaryCycle(ACTIVE, R21_MISSING);

    jobOn(EXECUTION).run();

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).executionDayMessage(), INVESTMENT, WARNING);
    verifyNoInteractions(flowService);
  }

  @Test
  void morningRun_whenTheLimitsCannotBeCalculated_saysSoAndFailsTheRun() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(NOTICE_DAY)).willThrow(new IllegalStateException("No NAV"));

    assertThatThrownBy(() -> jobOn(NOTICE_DAY).run()).isInstanceOf(IllegalStateException.class);

    verify(notificationService)
        .sendMessage("⚠️ SEB makselimiite ei saanud arvutada, vaata logi.", INVESTMENT, WARNING);
  }

  @Test
  void morningRun_whenTheLimitsCannotBeCalculatedAndSlackFails_stillFailsWithTheCalculationError() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    IllegalStateException calculationFailure = new IllegalStateException("No NAV");
    IllegalStateException slackFailure = new IllegalStateException("Slack down");
    given(flowService.calculateFlows(NOTICE_DAY)).willThrow(calculationFailure);
    willThrow(slackFailure).given(notificationService).sendMessage(anyString(), any(), any());

    assertThatThrownBy(() -> jobOn(NOTICE_DAY).run())
        .isSameAs(calculationFailure)
        .hasSuppressedException(slackFailure);
  }

  @Test
  void noticeDay_withAFundTheReportsHaveNoRowsFor_postsTheLimitsAsAWarning() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(NOTICE_DAY)).willReturn(tuk75FlowsOnly());

    jobOn(NOTICE_DAY).run();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, tuk75LimitOnly())
                .limitsMessage(),
            INVESTMENT,
            WARNING);
  }

  @Test
  void executionDay_withAFundTheReportsHaveNoRowsFor_warns() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(EXECUTION)).willReturn(tuk75FlowsOnly());

    jobOn(EXECUTION).run();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, tuk75LimitOnly())
                .executionDayMessage(),
            INVESTMENT,
            WARNING);
  }

  @Test
  void executionDay_withFreshReportsButNoLimitForEitherFund_warns() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(EXECUTION)).willReturn(Map.of());

    jobOn(EXECUTION).run();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, Map.of())
                .executionDayMessage(),
            INVESTMENT,
            WARNING);
  }

  @Test
  void upload_withAFundTheReportsHaveNoRowsFor_postsTheLimitsAsAWarning() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(AFTER_NOTICE_DAY)).willReturn(tuk75FlowsOnly());

    jobOn(AFTER_NOTICE_DAY)
        .onEpisReportProcessed(new EpisReportProcessed(1L, R21_RAVA, AFTER_NOTICE_DAY));

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, tuk75LimitOnly())
                .limitsMessage(),
            INVESTMENT,
            WARNING);
  }

  @Test
  void ravaPaymentDay_saysRavaIsPaidTodayAndToSetTheLimitsBack() {
    givenTheJanuaryCycle(ACTIVE, FRESH);

    jobOn(RAVA_DAY).run();

    verify(notificationService)
        .sendMessage(notice(FRESH).ravaPaymentDayMessage(), INVESTMENT, INFO);
  }

  @Test
  void postsNothingOnceTheCycleIsDone() {
    givenTheJanuaryCycle(DONE, FRESH);

    jobOn(LocalDate.of(2027, 1, 8)).run();

    verifyNoInteractions(notificationService);
  }

  @Test
  void postsNothingOutsideAPevaRavaPeriod() {
    given(periodService.getCurrentPeriod(any())).willReturn(Optional.empty());

    jobOn(NOTICE_DAY).run();

    verifyNoInteractions(notificationService);
  }

  @Test
  void rerun_postsTheLimitsNowWhenTheReportsAreFresh() {
    givenTheJanuaryCycle(DATA_VALID, FRESH);
    given(flowService.calculateFlows(WARNING_DAY)).willReturn(bothFundsFlows());

    jobOn(WARNING_DAY).onPevaRavaFlowRecalcRequested();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, bothFundsLimits())
                .limitsMessage(),
            INVESTMENT,
            INFO);
  }

  @Test
  void rerun_flagsTheReportsWhenOneIsMissing() {
    givenTheJanuaryCycle(DATA_VALID, R21_MISSING);

    jobOn(WARNING_DAY).onPevaRavaFlowRecalcRequested();

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).staleReportsMessage(), INVESTMENT, WARNING);
  }

  @Test
  void rerun_afterTheCycleSettled_postsNothing() {
    givenTheJanuaryCycle(DONE, FRESH);

    jobOn(LocalDate.of(2027, 2, 15)).onPevaRavaFlowRecalcRequested();

    verifyNoInteractions(notificationService, flowService);
  }

  @Test
  void rerun_onTheExecutionDay_postsTheExecutionDayReminderInsteadOfAPassedDeadline() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(EXECUTION)).willReturn(bothFundsFlows());

    jobOn(EXECUTION).onPevaRavaFlowRecalcRequested();

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, bothFundsLimits())
                .executionDayMessage(),
            INVESTMENT,
            INFO);
  }

  @Test
  void rerun_onTheRavaPaymentDay_saysToSetTheLimitsBack() {
    givenTheJanuaryCycle(ACTIVE, FRESH);

    jobOn(RAVA_DAY).onPevaRavaFlowRecalcRequested();

    verify(notificationService)
        .sendMessage(notice(FRESH).ravaPaymentDayMessage(), INVESTMENT, INFO);
    verifyNoInteractions(flowService);
  }

  @Test
  void rerun_whenTheLimitsCannotBeCalculated_saysSoAndFailsTheRun() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(NOTICE_DAY)).willThrow(new IllegalStateException("No NAV"));

    assertThatThrownBy(() -> jobOn(NOTICE_DAY).onPevaRavaFlowRecalcRequested())
        .isInstanceOf(IllegalStateException.class);

    verify(notificationService)
        .sendMessage("⚠️ SEB makselimiite ei saanud arvutada, vaata logi.", INVESTMENT, WARNING);
  }

  @Test
  void upload_whileTheOtherReportIsStillMissing_saysWhichOneIsStillNeeded() {
    givenTheJanuaryCycle(ACTIVE, R21_MISSING);

    jobOn(AFTER_NOTICE_DAY)
        .onEpisReportProcessed(new EpisReportProcessed(1L, R17_PEVA, AFTER_NOTICE_DAY));

    verify(notificationService)
        .sendMessage(notice(R21_MISSING).staleReportsMessage(), INVESTMENT, WARNING);
    verifyNoInteractions(flowService);
  }

  @Test
  void upload_betweenTheNoticeDayAndExecution_postsTheLimitsFromTheNewReport() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(AFTER_NOTICE_DAY)).willReturn(bothFundsFlows());

    jobOn(AFTER_NOTICE_DAY)
        .onEpisReportProcessed(new EpisReportProcessed(1L, R21_RAVA, AFTER_NOTICE_DAY));

    verify(notificationService)
        .sendMessage(
            new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), FRESH, bothFundsLimits())
                .limitsMessage(),
            INVESTMENT,
            INFO);
  }

  @Test
  void upload_beforeTheNoticeDay_postsNothing() {
    givenTheJanuaryCycle(DATA_VALID, FRESH);

    jobOn(LocalDate.of(2026, 12, 16))
        .onEpisReportProcessed(new EpisReportProcessed(1L, R21_RAVA, LocalDate.of(2026, 12, 16)));

    verifyNoInteractions(notificationService);
  }

  @Test
  void upload_ofAReportOtherThanR17OrR21_postsNothing() {
    givenTheJanuaryCycle(ACTIVE, FRESH);

    jobOn(AFTER_NOTICE_DAY)
        .onEpisReportProcessed(
            new EpisReportProcessed(1L, R16_FORECASTED_PAYMENTS, AFTER_NOTICE_DAY));

    verifyNoInteractions(notificationService);
  }

  @Test
  void upload_whenTheLimitsCannotBeCalculated_saysSoWithoutFailingTheUpload() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(AFTER_NOTICE_DAY))
        .willThrow(new IllegalStateException("No NAV"));

    jobOn(AFTER_NOTICE_DAY)
        .onEpisReportProcessed(new EpisReportProcessed(1L, R21_RAVA, AFTER_NOTICE_DAY));

    verify(notificationService)
        .sendMessage(
            "⚠️ SEB makselimiite ei saanud pärast R21 üleslaadimist arvutada, vaata logi.",
            INVESTMENT,
            WARNING);
  }

  @Test
  void upload_whenSlackFails_doesNotFailTheUpload() {
    givenTheJanuaryCycle(ACTIVE, FRESH);
    given(flowService.calculateFlows(AFTER_NOTICE_DAY)).willReturn(bothFundsFlows());
    willThrow(new IllegalStateException("Slack down"))
        .given(notificationService)
        .sendMessage(anyString(), any(), any());

    assertThatCode(
            () ->
                jobOn(AFTER_NOTICE_DAY)
                    .onEpisReportProcessed(new EpisReportProcessed(1L, R21_RAVA, AFTER_NOTICE_DAY)))
        .doesNotThrowAnyException();
  }

  private PevaRavaFlowRecalcJob jobOn(LocalDate day) {
    Clock clock = Clock.fixed(day.atTime(LocalTime.of(9, 0)).atZone(TALLINN).toInstant(), TALLINN);
    return new PevaRavaFlowRecalcJob(clock, publicHolidays, notices, notificationService);
  }

  private void givenTheJanuaryCycle(PevaRavaPhase phase, PevaRavaReportUploads uploads) {
    FundCycleTimeline timeline =
        new FundCycleTimeline(LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 29), true, false);
    given(periodService.getCurrentPeriod(any()))
        .willReturn(
            Optional.of(
                new PevaRavaPeriod(
                    phase,
                    new PevaRavaCycle(LocalDate.of(2026, 11, 30), EXECUTION),
                    timeline,
                    timeline)));
    given(cycleRepository.findUploadsByExecDate(EXECUTION)).willReturn(Optional.of(uploads));
  }

  private PevaRavaLimitNotice notice(PevaRavaReportUploads uploads) {
    return new PevaRavaLimitNotice(calendar.datesFor(EXECUTION), uploads, Map.of());
  }

  private static Map<TulevaFund, PevaRavaFlows> bothFundsFlows() {
    return Map.of(
        TUK75, flows("30000", "-50000", "120000", "400000"),
        TUK00, flows("10000", "80000", "60000", "275000"));
  }

  private static Map<TulevaFund, PevaRavaPaymentLimit> bothFundsLimits() {
    return Map.of(
        TUK75,
        new PevaRavaPaymentLimit(
            new BigDecimal("80000"), new BigDecimal("120000"), new BigDecimal("400000")),
        TUK00,
        new PevaRavaPaymentLimit(
            new BigDecimal("10000"), new BigDecimal("60000"), new BigDecimal("275000")));
  }

  private static Map<TulevaFund, PevaRavaFlows> tuk75FlowsOnly() {
    return Map.of(TUK75, bothFundsFlows().get(TUK75));
  }

  private static Map<TulevaFund, PevaRavaPaymentLimit> tuk75LimitOnly() {
    return Map.of(TUK75, bothFundsLimits().get(TUK75));
  }

  private static PevaRavaFlows flows(String pik, String switchingNet, String rava, String limit) {
    return new PevaRavaFlows(
        new BigDecimal(pik),
        new BigDecimal(switchingNet),
        new BigDecimal(rava),
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        new BigDecimal(limit),
        BigDecimal.ZERO);
  }
}
