package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.ApplicationOutcome.APPLIED;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.ApplicationOutcome.SUPERSEDED;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.admin.StatedMachine;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Decision;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class OfficialValuesApplyServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-04T22:50:00Z");
  private static final LocalDate TALLINN_TODAY = LocalDate.of(2026, 12, 5);

  private final OfficialValuesCheckRepository checks = mock(OfficialValuesCheckRepository.class);
  private final OfficialValuesApplier applier = mock(OfficialValuesApplier.class);
  private final OfficialValuesCheckNotifier notifier = mock(OfficialValuesCheckNotifier.class);
  private final OfficialValuesApplyService service =
      new OfficialValuesApplyService(checks, applier, notifier, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void theChecksDueOnTheTallinnDayAreAppliedLisa2BeforeLisa1WhateverOrderTheyWereCheckedIn() {
    var model = check(1, MODEL_PORTFOLIO);
    var fundLimit = check(2, FUND_LIMIT);
    var positionLimit = check(3, POSITION_LIMIT);
    given(checks.findUndecidedApplicableAsOf(TALLINN_TODAY))
        .willReturn(List.of(model, fundLimit, positionLimit));
    given(applier.apply(any())).willAnswer(invocation -> applied(invocation.getArgument(0)));

    service.applyDue();

    var order = inOrder(applier);
    order.verify(applier).apply(positionLimit.stored());
    order.verify(applier).apply(fundLimit.stored());
    order.verify(applier).apply(model.stored());
  }

  @Test
  void aCheckThatFailsToApplyIsLeftUndecidedForTheNextRunAndTheOthersAreStillApplied() {
    var failing = check(1, POSITION_LIMIT);
    var next = check(2, POSITION_LIMIT);
    given(checks.findUndecidedApplicableAsOf(TALLINN_TODAY)).willReturn(List.of(failing, next));
    var failure = new IllegalStateException("database down");
    given(applier.apply(failing.stored())).willThrow(failure);
    var decision = applied(next.stored());
    given(applier.apply(next.stored())).willReturn(decision);

    service.applyDue();

    then(notifier).should().decided(next.stored(), decision);
    then(notifier).should(never()).decided(eq(failing.stored()), any());
    then(notifier).should().failedToApply(failing.stored(), failure);
  }

  @Test
  void aModelWaitsForTheNextRunWhenALimitCheckOfItsFundFailsToApplyFirst() {
    var failingLimit = check(1, POSITION_LIMIT, TUK75);
    var fundLimit = check(2, FUND_LIMIT, TUK75);
    var model = check(3, MODEL_PORTFOLIO, TUK75);
    given(checks.findUndecidedApplicableAsOf(TALLINN_TODAY))
        .willReturn(List.of(model, failingLimit, fundLimit));
    var failure = new IllegalStateException("database down");
    given(applier.apply(failingLimit.stored())).willThrow(failure);
    given(applier.apply(fundLimit.stored())).willReturn(applied(fundLimit.stored()));

    service.applyDue();

    then(applier).should().apply(fundLimit.stored());
    then(applier).should(never()).apply(model.stored());
    then(notifier).should().failedToApply(failingLimit.stored(), failure);
    then(notifier).should(never()).decided(eq(model.stored()), any());
  }

  @Test
  void aModelOfAnotherFundIsAppliedWhenOnlyTheLimitCheckOfOneFundFailsToApply() {
    var failingLimit = check(1, POSITION_LIMIT, TUK75);
    var blockedModel = check(2, MODEL_PORTFOLIO, TUK75);
    var otherFundsModel = check(3, MODEL_PORTFOLIO, TUK00);
    given(checks.findUndecidedApplicableAsOf(TALLINN_TODAY))
        .willReturn(List.of(blockedModel, otherFundsModel, failingLimit));
    given(applier.apply(failingLimit.stored())).willThrow(new IllegalStateException("down"));
    var decision = applied(otherFundsModel.stored());
    given(applier.apply(otherFundsModel.stored())).willReturn(decision);

    service.applyDue();

    then(applier).should(never()).apply(blockedModel.stored());
    then(notifier).should().decided(otherFundsModel.stored(), decision);
  }

  @Test
  void aFundCodeIsMatchedAsTheCheckerReadsItWhenAFailedLimitNamesSeveralFunds() {
    var failingLimit =
        check(1, FUND_LIMIT, List.of(Map.of("fund", " TUK75 "), Map.of("fund", "TUK00\t")));
    var tuk75Model = check(2, MODEL_PORTFOLIO, TUK75);
    var tuk00Model = check(3, MODEL_PORTFOLIO, List.of(Map.of("fund", " TUK00")));
    var otherFundsModel = check(4, MODEL_PORTFOLIO, List.of(Map.of("fund", "TUV100 ")));
    given(checks.findUndecidedApplicableAsOf(TALLINN_TODAY))
        .willReturn(List.of(tuk75Model, tuk00Model, otherFundsModel, failingLimit));
    given(applier.apply(failingLimit.stored())).willThrow(new IllegalStateException("down"));
    var decision = applied(otherFundsModel.stored());
    given(applier.apply(otherFundsModel.stored())).willReturn(decision);

    service.applyDue();

    then(applier).should(never()).apply(tuk75Model.stored());
    then(applier).should(never()).apply(tuk00Model.stored());
    then(notifier).should().decided(otherFundsModel.stored(), decision);
  }

  @Test
  void theJobAppliesWhatIsDue() {
    var applyService = mock(OfficialValuesApplyService.class);

    new OfficialValuesApplyJob(applyService).applyDue();

    then(applyService).should().applyDue();
  }

  @Test
  void aSupersededCheckIsPostedAsInformationNamingTheLaterCheckThatReplacesIt() {
    var notifications = mock(OperationsNotificationService.class);
    var stored = check(5, POSITION_LIMIT).stored();

    new OfficialValuesCheckNotifier(notifications)
        .decided(stored, new Decision(stored.id(), SUPERSEDED, List.of(), List.of(), 0, 0));

    then(notifications)
        .should()
        .sendMessage(
            """
            Official values superseded, not applied: knowledge/example.md POSITION_LIMIT version 01.12.2026, effective 2026-12-01
            Cause: a later applicable check of the same version replaces it
            Action: none, the later check is applied instead (check 5, https://example.org/pull/1)""",
            INVESTMENT,
            INFO);
  }

  @Test
  void aFailedPostOfADecisionDoesNotThrow() {
    var notifications = mock(OperationsNotificationService.class);
    var stored = check(1, POSITION_LIMIT).stored();
    willThrow(new IllegalStateException("Slack down"))
        .given(notifications)
        .sendMessage(any(), any(), any());

    new OfficialValuesCheckNotifier(notifications).decided(stored, applied(stored));

    then(notifications).should().sendMessage(any(), any(), any());
  }

  @Test
  void aFailedApplyIsPostedWithItsCauseAndWhoActsUntilItApplies() {
    var notifications = mock(OperationsNotificationService.class);
    var stored = check(4, MODEL_PORTFOLIO).stored();

    new OfficialValuesCheckNotifier(notifications)
        .failedToApply(stored, new IllegalStateException("database down"));

    then(notifications)
        .should()
        .sendMessage(
            """
            Official values NOT applied, the apply job failed: knowledge/example.md MODEL_PORTFOLIO version 01.12.2026, effective 2026-12-01
            Cause: IllegalStateException: database down
            Action: IT to read the log for check 4; the job retries at :50 every hour and posts this until it applies (https://example.org/pull/1)""",
            INVESTMENT,
            WARNING);
  }

  private static Decision applied(StoredCheck check) {
    return new Decision(check.id(), APPLIED, List.of(), List.of(), 1, 0);
  }

  private static OfficialValuesCheck check(long id, OfficialValueKind kind) {
    return check(id, kind, List.of());
  }

  private static OfficialValuesCheck check(long id, OfficialValueKind kind, TulevaFund fund) {
    return check(id, kind, List.of(Map.of("fund", fund.name())));
  }

  private static OfficialValuesCheck check(
      long id, OfficialValueKind kind, List<Map<String, String>> rows) {
    var check =
        OfficialValuesCheck.of(
            new OfficialValuesCheckRequest(
                "knowledge/example.md",
                "0123456789abcdef0123456789abcdef01234567",
                "01.12.2026",
                LocalDate.of(2026, 12, 1),
                "https://example.org/pull/1",
                "https://example.org/decision/1",
                kind,
                rows,
                null),
            new Outcome(List.of(), List.of()),
            new StatedMachine("key", "officialvaluestest", "jti-" + id),
            NOW);
    ReflectionTestUtils.setField(check, "id", id);
    return check;
  }
}
