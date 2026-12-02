package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.*;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.COMPLETENESS;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.FUND_IN_REPORT;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.ISIN_MATCH;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.NAV_FLOW_CONSISTENCY;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.UNSETTLED_TRADES;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class HealthCheckNotifierTest {

  private static final LocalDate DATE = LocalDate.of(2026, 4, 15);
  private static final Instant NOW = Instant.parse("2026-04-16T06:10:00Z");
  private static final Instant CHECKED_AT = Instant.parse("2026-04-16T06:09:58Z");

  @Mock HealthCheckEventRepository eventRepository;
  @Mock HealthCheckAlertRepository alertRepository;
  @Mock PlatformTransactionManager transactionManager;
  HealthCheckNotifier notifier;

  @BeforeEach
  void setUp() {
    notifier =
        new HealthCheckNotifier(
            new HealthCheckEventLog(eventRepository),
            new HealthCheckAlertOutbox(alertRepository, Clock.fixed(NOW, UTC)),
            new TransactionTemplate(transactionManager));
  }

  @Test
  void silentWhenNoIssuesAndNoPriorState() {
    var result = new HealthCheckResult(TUK75, DATE, List.of());

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isFalse();
    verify(alertRepository, never()).recordNotPosted(any(), any(), any(), any());
  }

  @Test
  void sendsImportBlockedOnFirstFail() {
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isTrue();
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("IMPORT BLOCKED"), eq(NOW));
    verify(alertRepository)
        .recordNotPosted(eq(SEB), eq(DATE), contains("source files need to be fixed"), eq(NOW));
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("[FAIL]"), eq(NOW));
  }

  @Test
  void aBlockedImportSaysHowToGetACorrectedFileIn() {
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");

    notifier.notify(
        SEB,
        DATE,
        List.of(new HealthCheckResult(TUK75, DATE, List.of(finding))),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            contains(
                "Fix: ask SEB to resend the file, or email a corrected"
                    + " TULEVA_pos_raport_20260415_korrigeeritud.csv from funds@tuleva.ee to"
                    + " funds@tuleva.ee only"),
            eq(NOW));
  }

  @Test
  void theHeaderGivesEveryFundsImportStatus() {
    var failed = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");
    var warned = new HealthCheckFinding(TUV100, COMPLETENESS, WARNING, "TUV100: no CASH");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of(failed)),
            new HealthCheckResult(TUV100, DATE, List.of(warned)),
            new HealthCheckResult(TUK00, DATE, List.of())),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            contains("Funds: TUK75 blocked, TUV100 imported with warnings, TUK00 imported"),
            eq(NOW));
  }

  @Test
  void aFundMissingFromTheReportIsAWarningThatSaysWhatToAskSebFor() {
    var missing =
        new HealthCheckFinding(
            TUV100,
            FUND_IN_REPORT,
            WARNING,
            "TUV100: not in SEB's position report for navDate=2026-04-15. Ask SEB to resend the"
                + " report with TUV100 before the 15:20 NAV");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of()),
            HealthCheckResult.missingFromReport(DATE, missing)),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            SEB,
            DATE,
            "Import warning: SEB 2026-04-15 — TUV100 not imported\n"
                + "Funds: TUK75 imported, TUV100 not in the report\n"
                + "\n⚠️ [WARNING] FUND_IN_REPORT TUV100: TUV100: not in SEB's position report for"
                + " navDate=2026-04-15. Ask SEB to resend the report with TUV100 before the 15:20"
                + " NAV",
            NOW);
  }

  @Test
  void aPresenceWarningThatReadsTheSameForSeveralFundsIsOneLineNamingThem() {
    var rowsNotRead =
        "none of the 12 rows in SEB's position report for navDate=2026-04-15 could be read as"
            + " fund positions: check the file and the parser";

    notifier.notify(
        SEB,
        DATE,
        List.of(
            HealthCheckResult.notReadFromReport(
                DATE, new HealthCheckFinding(TUK75, FUND_IN_REPORT, WARNING, rowsNotRead)),
            HealthCheckResult.notReadFromReport(
                DATE, new HealthCheckFinding(TUV100, FUND_IN_REPORT, WARNING, rowsNotRead))),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            SEB,
            DATE,
            "Import warning: SEB 2026-04-15 — TUK75, TUV100 not imported\n"
                + "Funds: TUK75 not read from the report, TUV100 not read from the report\n"
                + "\n⚠️ [WARNING] FUND_IN_REPORT TUK75, TUV100: "
                + rowsNotRead,
            NOW);
  }

  @Test
  void anyOtherCheckKeepsOneLinePerFindingEvenWhenFindingsReadTheSame() {
    var thresholdMissing = "NAV flow could not be reconciled: threshold is not configured yet";
    var noCash = new HealthCheckFinding(TUK75, COMPLETENESS, WARNING, "no CASH");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(
                TUK75,
                DATE,
                List.of(
                    noCash,
                    noCash,
                    new HealthCheckFinding(
                        TUK75, NAV_FLOW_CONSISTENCY, NOT_RUN, thresholdMissing))),
            new HealthCheckResult(
                TUV100,
                DATE,
                List.of(
                    new HealthCheckFinding(
                        TUV100, NAV_FLOW_CONSISTENCY, NOT_RUN, thresholdMissing)))),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            SEB,
            DATE,
            "Import warning: SEB 2026-04-15\n"
                + "Funds: TUK75 imported with warnings, TUV100 imported, a check could not run\n"
                + "\n⚠️ [WARNING] COMPLETENESS TUK75: no CASH"
                + "\n⚠️ [WARNING] COMPLETENESS TUK75: no CASH"
                + "\n⏸ [NOT_RUN] NAV_FLOW_CONSISTENCY TUK75: "
                + thresholdMissing
                + "\n⏸ [NOT_RUN] NAV_FLOW_CONSISTENCY TUV100: "
                + thresholdMissing,
            NOW);
  }

  @Test
  void presenceWarningsThatClearTogetherClearInOneLineWhileOtherChecksClearPerFund() {
    givenPreviousSeverity(TUK75, FUND_IN_REPORT, WARNING);
    givenPreviousSeverity(TUV100, FUND_IN_REPORT, WARNING);
    givenPreviousSeverity(TUK75, ISIN_MATCH, FAIL);

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of()),
            new HealthCheckResult(TUV100, DATE, List.of())),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            SEB,
            DATE,
            "✅ Import cleared: SEB 2026-04-15\n"
                + "Funds: TUK75 imported, TUV100 imported\n"
                + "\n[CLEARED] ISIN_MATCH TUK75"
                + "\n[CLEARED] FUND_IN_REPORT TUK75, TUV100",
            NOW);
  }

  @Test
  void aFundMissingFromTheReportWhosePositionsWereImportedEarlierSaysTheyStayInUse() {
    var missing =
        new HealthCheckFinding(
            TUV100, FUND_IN_REPORT, WARNING, "TUV100: not in SEB's position report");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of()),
            HealthCheckResult.missingFromReport(DATE, missing)),
        Map.of(TUV100, Instant.parse("2026-04-16T06:10:00Z")),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            startsWith(
                "Import warning: SEB 2026-04-15 — TUV100 positions written 2026-04-16 09:10 stay"
                    + " in use for NAV\n"
                    + "Funds: TUK75 imported, TUV100 not in the report (earlier positions in"
                    + " use)\n"),
            eq(NOW));
  }

  @Test
  void aBlockedImportAlsoSaysWhatIsLeftInUseForAFundMissingFromTheReport() {
    var failed = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");
    var missing =
        new HealthCheckFinding(
            TUV100, FUND_IN_REPORT, WARNING, "TUV100: not in SEB's position report");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of(failed)),
            HealthCheckResult.missingFromReport(DATE, missing)),
        Map.of(TUV100, Instant.parse("2026-04-16T06:10:00Z")),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            startsWith(
                "IMPORT BLOCKED: SEB 2026-04-15 — TUK75 not imported; TUV100 positions written"
                    + " 2026-04-16 09:10 stay in use for NAV, source files need to be fixed\n"
                    + "Funds: TUK75 blocked, TUV100 not in the report (earlier positions in"
                    + " use)\n"),
            eq(NOW));
  }

  @Test
  void importBlockedHeaderNamesOnlyTheBlockedFunds() {
    var failed = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");
    var warned = new HealthCheckFinding(TUV100, COMPLETENESS, WARNING, "TUV100: no CASH");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of(failed)),
            new HealthCheckResult(TUV100, DATE, List.of(warned))),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            contains("IMPORT BLOCKED: SEB 2026-04-15 — TUK75 not imported"),
            eq(NOW));
  }

  @Test
  void aBlockedFundWhosePositionsWereImportedEarlierSaysTheyStayInUse() {
    var stalePayable =
        new HealthCheckFinding(
            TUK75,
            UNSETTLED_TRADES,
            FAIL,
            "Trade payables 2000.00, open buys 1000.00, excess 1000.00, NAV too low."
                + " No trade left SEB's trade list");
    var unknownIsin = new HealthCheckFinding(TUV100, ISIN_MATCH, FAIL, "TUV100: unknown ISIN");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of(stalePayable)),
            new HealthCheckResult(TUV100, DATE, List.of(unknownIsin))),
        Map.of(TUK75, Instant.parse("2026-04-16T06:10:00Z")),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            startsWith(
                "IMPORT BLOCKED: SEB 2026-04-15 — TUV100 not imported; TUK75 positions written"
                    + " 2026-04-16 09:10 stay in use for NAV, source files need to be fixed\n"
                    + "Funds: TUK75 blocked (earlier positions in use), TUV100 blocked\n"),
            eq(NOW));
  }

  @Test
  void sendsWarningWhenNoFails() {
    var finding = new HealthCheckFinding(TUK75, COMPLETENESS, WARNING, "TUK75: no CASH");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isTrue();
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("Import warning"), eq(NOW));
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("[WARNING]"), eq(NOW));
  }

  // A check that declined to answer is not a clean import and not a warning about the fund, so
  // it has to read as its own thing rather than borrowing either headline.
  @Test
  void sendsCouldNotRunWhenACheckDeclinedToAnswer() {
    var finding =
        new HealthCheckFinding(
            TUK75, NAV_FLOW_CONSISTENCY, NOT_RUN, "TUK75: unpricedHoldings=IE00A");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isTrue();
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("could not run"), eq(NOW));
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("[NOT_RUN]"), eq(NOW));
  }

  @Test
  void includesProviderAndDateInMessage() {
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "test");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("SEB"), eq(NOW));
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("2026-04-15"), eq(NOW));
  }

  @Test
  void silentWhenSeverityUnchangedFromPriorRun() {
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));
    givenPreviousSeverity(ISIN_MATCH, FAIL);

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isFalse();
    verify(alertRepository, never()).recordNotPosted(any(), any(), any(), any());
  }

  @Test
  void sendsWarningWhenSeverityDropsFromFailToWarning() {
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, WARNING, "TUK75: soft issue");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));
    givenPreviousSeverity(ISIN_MATCH, FAIL);

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isTrue();
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("Import warning"), eq(NOW));
  }

  @Test
  void sendsClearedWhenResolvedAfterPriorFail() {
    var result = new HealthCheckResult(TUK75, DATE, List.of());
    givenPreviousSeverity(ISIN_MATCH, FAIL);

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isTrue();
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("Import cleared"), eq(NOW));
    verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), contains("[CLEARED]"), eq(NOW));
  }

  @Test
  void resultsOfAnImportThatStartedBeforeOneThatAlreadySavedItsOwnAreDroppedUnsaved() {
    given(eventRepository.existsByFundAndCheckDateAndCreatedAtAfter(TUK75, DATE, CHECKED_AT))
        .willReturn(true);
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");

    var notified =
        notifier.notify(
            SEB,
            DATE,
            List.of(new HealthCheckResult(TUK75, DATE, List.of(finding))),
            Map.of(),
            CHECKED_AT);

    assertThat(notified).isFalse();
    var inOrder = inOrder(alertRepository, eventRepository, transactionManager);
    inOrder.verify(alertRepository).lockTransitionsUntilCommit();
    inOrder
        .verify(eventRepository)
        .existsByFundAndCheckDateAndCreatedAtAfter(TUK75, DATE, CHECKED_AT);
    inOrder.verify(transactionManager).commit(any());
    verify(eventRepository, never()).save(any(HealthCheckEvent.class));
    verify(alertRepository, never()).recordNotPosted(any(), any(), any(), any());
  }

  @Test
  void savesAnEventForEveryCheckTypeWithTheSeverityItsFindingsGive() {
    var missingCash = new HealthCheckFinding(TUK75, COMPLETENESS, FAIL, "missing CASH");

    notifier.notify(
        SEB,
        DATE,
        List.of(new HealthCheckResult(TUK75, DATE, List.of(missingCash))),
        Map.of(),
        CHECKED_AT);

    verify(eventRepository)
        .save(
            HealthCheckEvent.builder()
                .fund(TUK75)
                .checkDate(DATE)
                .checkType(COMPLETENESS)
                .issuesFound(true)
                .severity(FAIL)
                .result(Map.of("findings", List.of(missingCash)))
                .createdAt(CHECKED_AT)
                .build());
    verify(eventRepository)
        .save(
            HealthCheckEvent.builder()
                .fund(TUK75)
                .checkDate(DATE)
                .checkType(ISIN_MATCH)
                .issuesFound(false)
                .severity(PASS)
                .result(Map.of("findings", List.of()))
                .createdAt(CHECKED_AT)
                .build());
    verify(eventRepository, times(HealthCheckType.values().length))
        .save(any(HealthCheckEvent.class));
  }

  @Test
  void aFundMissingFromTheReportGetsItsPresenceWarningSavedAsItsOnlyEvent() {
    var missing =
        new HealthCheckFinding(
            TUV100, FUND_IN_REPORT, WARNING, "TUV100: not in SEB's position report");

    notifier.notify(
        SEB,
        DATE,
        List.of(HealthCheckResult.missingFromReport(DATE, missing)),
        Map.of(),
        CHECKED_AT);

    verify(eventRepository)
        .save(
            HealthCheckEvent.builder()
                .fund(TUV100)
                .checkDate(DATE)
                .checkType(FUND_IN_REPORT)
                .issuesFound(true)
                .severity(WARNING)
                .result(
                    Map.of("findings", List.of(missing), "reportPresence", "MISSING_FROM_REPORT"))
                .createdAt(CHECKED_AT)
                .build());
    verify(eventRepository).save(any(HealthCheckEvent.class));
  }

  @Test
  void theChecksEventsAndTheirAlertAreSavedInOneTransaction() {
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");

    var notified =
        notifier.notify(
            SEB,
            DATE,
            List.of(new HealthCheckResult(TUK75, DATE, List.of(finding))),
            Map.of(),
            CHECKED_AT);

    assertThat(notified).isTrue();
    var inOrder = inOrder(transactionManager, eventRepository, alertRepository);
    inOrder.verify(transactionManager).getTransaction(any());
    inOrder
        .verify(eventRepository, times(HealthCheckType.values().length))
        .save(any(HealthCheckEvent.class));
    inOrder
        .verify(alertRepository)
        .recordNotPosted(eq(SEB), eq(DATE), startsWith("IMPORT BLOCKED"), eq(NOW));
    inOrder.verify(transactionManager).commit(any());
    verifyNoMoreInteractions(transactionManager);
  }

  @Test
  void anotherImportWaitsForThisOneBeforeItSavesEventsOrReadsTheEarlierOnes() {
    notifier.notify(
        SEB, DATE, List.of(new HealthCheckResult(TUK75, DATE, List.of())), Map.of(), CHECKED_AT);

    var inOrder = inOrder(transactionManager, alertRepository, eventRepository);
    inOrder.verify(transactionManager).getTransaction(any());
    inOrder.verify(alertRepository).lockTransitionsUntilCommit();
    inOrder
        .verify(eventRepository)
        .existsByFundAndCheckDateAndCreatedAtAfter(TUK75, DATE, CHECKED_AT);
    inOrder
        .verify(eventRepository, times(HealthCheckType.values().length))
        .save(any(HealthCheckEvent.class));
    inOrder
        .verify(eventRepository, times(HealthCheckType.values().length))
        .findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(any(), any(), any());
    inOrder.verify(transactionManager).commit(any());
  }

  @Test
  void theEventsOfAStateThatNeedsNoAlertAreStillCommitted() {
    var notified =
        notifier.notify(
            SEB,
            DATE,
            List.of(new HealthCheckResult(TUK75, DATE, List.of())),
            Map.of(),
            CHECKED_AT);

    assertThat(notified).isFalse();
    verify(eventRepository, times(HealthCheckType.values().length))
        .save(any(HealthCheckEvent.class));
    verify(transactionManager).commit(any());
    verify(transactionManager, never()).rollback(any());
  }

  @Test
  void anAlertThatCannotBeSavedRollsBackTheEventsSavedWithItAndDoesNotStopTheImport() {
    given(alertRepository.recordNotPosted(eq(SEB), eq(DATE), anyString(), eq(NOW)))
        .willThrow(new DataAccessResourceFailureException("database down"));
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");

    var notified =
        notifier.notify(
            SEB,
            DATE,
            List.of(new HealthCheckResult(TUK75, DATE, List.of(finding))),
            Map.of(),
            CHECKED_AT);

    assertThat(notified).isFalse();
    var inOrder = inOrder(transactionManager, eventRepository, alertRepository);
    inOrder.verify(transactionManager).getTransaction(any());
    inOrder
        .verify(eventRepository, times(HealthCheckType.values().length))
        .save(any(HealthCheckEvent.class));
    inOrder.verify(alertRepository).recordNotPosted(eq(SEB), eq(DATE), anyString(), eq(NOW));
    inOrder.verify(transactionManager).rollback(any());
    verifyNoMoreInteractions(transactionManager);
  }

  @Test
  void aCheckWhoseEarlierStateCannotBeReadRollsBackItsEventsRaisesNoAlertAndDoesNotStopTheImport() {
    given(
            eventRepository.findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(
                any(), any(), any()))
        .willThrow(new RuntimeException("database down"));
    var finding = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "test");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    var notified = notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT);

    assertThat(notified).isFalse();
    verify(alertRepository, never()).recordNotPosted(any(), any(), any(), any());
    verify(transactionManager).rollback(any());
    verify(transactionManager, never()).commit(any());
  }

  // A check that could not run for a new reason needs saying out loud: the reasons call for
  // different work, and severity alone cannot tell a missing threshold row from an unexplained
  // exit.
  @Test
  void sendsAgainWhenTheReasonACheckCouldNotRunChanges() {
    givenPreviousNotRun(NAV_FLOW_CONSISTENCY, "could not be reconciled: no threshold configured");
    var finding =
        new HealthCheckFinding(
            TUK75,
            NAV_FLOW_CONSISTENCY,
            NOT_RUN,
            "could not be reconciled: unexplainedExits=IE00A");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    assertThat(notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT)).isTrue();
  }

  @Test
  void postsAgainWhenAFundsPresenceWarningMovesFromAMissingFundToRowsThatCouldNotBeRead() {
    givenPreviousPresence(
        HealthCheckResult.missingFromReport(
            DATE, new HealthCheckFinding(TUK75, FUND_IN_REPORT, WARNING, "has no fund rows")));
    var notRead =
        HealthCheckResult.notReadFromReport(
            DATE, new HealthCheckFinding(TUK75, FUND_IN_REPORT, WARNING, "rows not read"));

    assertThat(notifier.notify(SEB, DATE, List.of(notRead), Map.of(), CHECKED_AT)).isTrue();
    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            contains("⚠️ [WARNING] FUND_IN_REPORT TUK75: rows not read"),
            eq(NOW));
  }

  @Test
  void silentWhileAFundStaysMissingFromTheReportEvenAsItsNavDeadlinePasses() {
    givenPreviousPresence(
        HealthCheckResult.missingFromReport(
            DATE,
            new HealthCheckFinding(TUK75, FUND_IN_REPORT, WARNING, "resend before the 11:00 NAV")));
    var stillMissing =
        HealthCheckResult.missingFromReport(
            DATE, new HealthCheckFinding(TUK75, FUND_IN_REPORT, WARNING, "resend"));

    assertThat(notifier.notify(SEB, DATE, List.of(stillMissing), Map.of(), CHECKED_AT)).isFalse();
  }

  @Test
  void aFundBackInTheReportIsNoClearedImportWhileAnotherFundIsStillMissing() {
    givenPreviousSeverity(TKF100, FUND_IN_REPORT, WARNING);
    var stillMissing =
        HealthCheckResult.missingFromReport(
            DATE, new HealthCheckFinding(TUV100, FUND_IN_REPORT, WARNING, "resend"));
    givenPreviousPresence(stillMissing);

    var notified =
        notifier.notify(
            SEB,
            DATE,
            List.of(new HealthCheckResult(TKF100, DATE, List.of()), stillMissing),
            Map.of(TUV100, Instant.parse("2026-04-16T06:10:00Z")),
            CHECKED_AT);

    assertThat(notified).isTrue();
    verify(alertRepository)
        .recordNotPosted(
            SEB,
            DATE,
            "Import warning: SEB 2026-04-15 — TUV100 positions written 2026-04-16 09:10 stay in"
                + " use for NAV\n"
                + "Funds: TKF100 imported, TUV100 not in the report (earlier positions in use)\n"
                + "\n[CLEARED] FUND_IN_REPORT TKF100",
            NOW);
  }

  @Test
  void readsAChecksEarlierEventsOnceToDecideWhetherToPost() {
    var stillMissing =
        HealthCheckResult.missingFromReport(
            DATE, new HealthCheckFinding(TUK75, FUND_IN_REPORT, WARNING, "resend"));
    givenPreviousPresence(stillMissing);

    notifier.notify(SEB, DATE, List.of(stillMissing), Map.of(), CHECKED_AT);

    verify(eventRepository)
        .findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(TUK75, DATE, FUND_IN_REPORT);
  }

  @Test
  void silentWhenTheSameCheckCouldNotRunForTheSameReason() {
    givenPreviousNotRun(NAV_FLOW_CONSISTENCY, "could not be reconciled: no threshold configured");
    var finding =
        new HealthCheckFinding(
            TUK75,
            NAV_FLOW_CONSISTENCY,
            NOT_RUN,
            "could not be reconciled: no threshold configured");
    var result = new HealthCheckResult(TUK75, DATE, List.of(finding));

    assertThat(notifier.notify(SEB, DATE, List.of(result), Map.of(), CHECKED_AT)).isFalse();
  }

  @Test
  void importBlockedHeaderNamesAFundWhoseFailIsUnchangedSinceTheLastRun() {
    givenPreviousSeverity(ISIN_MATCH, FAIL);
    var unchangedFail = new HealthCheckFinding(TUK75, ISIN_MATCH, FAIL, "TUK75: unknown ISIN");
    var newFail = new HealthCheckFinding(TUV100, COMPLETENESS, FAIL, "TUV100: negative SECURITY");

    notifier.notify(
        SEB,
        DATE,
        List.of(
            new HealthCheckResult(TUK75, DATE, List.of(unchangedFail)),
            new HealthCheckResult(TUV100, DATE, List.of(newFail))),
        Map.of(),
        CHECKED_AT);

    verify(alertRepository)
        .recordNotPosted(
            eq(SEB),
            eq(DATE),
            contains("IMPORT BLOCKED: SEB 2026-04-15 — TUK75, TUV100 not imported"),
            eq(NOW));
  }

  private void givenPreviousPresence(HealthCheckResult previous) {
    var stored =
        HealthCheckEvent.builder()
            .severity(WARNING)
            .result(previous.eventResult(FUND_IN_REPORT, previous.findings()))
            .build();
    lenient()
        .doReturn(List.of(stored, stored))
        .when(eventRepository)
        .findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(
            previous.fund(), DATE, FUND_IN_REPORT);
  }

  private void givenPreviousNotRun(HealthCheckType checkType, String message) {
    var stored =
        HealthCheckEvent.builder()
            .severity(NOT_RUN)
            .result(Map.of("findings", List.of(Map.of("message", message))))
            .build();
    lenient()
        .doReturn(List.of(stored, stored))
        .when(eventRepository)
        .findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(TUK75, DATE, checkType);
  }

  private void givenPreviousSeverity(HealthCheckType checkType, HealthCheckSeverity severity) {
    givenPreviousSeverity(TUK75, checkType, severity);
  }

  private void givenPreviousSeverity(
      TulevaFund fund, HealthCheckType checkType, HealthCheckSeverity severity) {
    var current = HealthCheckEvent.builder().severity(severity).build();
    var previous = HealthCheckEvent.builder().severity(severity).build();
    lenient()
        .doReturn(List.of(current, previous))
        .when(eventRepository)
        .findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(fund, DATE, checkType);
  }
}
