package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class OfficialValuesApplyService {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final List<OfficialValueKind> LISA_2_BEFORE_LISA_1 =
      List.of(POSITION_LIMIT, FUND_LIMIT, MODEL_PORTFOLIO);

  private final OfficialValuesCheckRepository checks;
  private final OfficialValuesApplier applier;
  private final OfficialValuesCheckNotifier notifier;
  private final Clock clock;

  void applyDue() {
    var due =
        checks.findUndecidedApplicableAsOf(LocalDate.now(clock.withZone(TALLINN))).stream()
            .map(OfficialValuesCheck::stored)
            .sorted(comparing(check -> LISA_2_BEFORE_LISA_1.indexOf(check.kind())))
            .toList();
    Set<TulevaFund> fundsWithAFailedLimit =
        due.stream()
            .filter(check -> check.kind() != MODEL_PORTFOLIO)
            .map(check -> Map.entry(check, apply(check)))
            .filter(attempt -> attempt.getValue() == Attempt.FAILED)
            .flatMap(attempt -> attempt.getKey().fundsAsTheCheckerReadsThem().stream())
            .collect(toSet());
    due.stream()
        .filter(check -> check.kind() == MODEL_PORTFOLIO)
        .forEach(model -> applyUnlessItsFundsLimitFailed(model, fundsWithAFailedLimit));
  }

  private void applyUnlessItsFundsLimitFailed(
      StoredCheck model, Set<TulevaFund> fundsWithAFailedLimit) {
    if (Collections.disjoint(model.fundsAsTheCheckerReadsThem(), fundsWithAFailedLimit)) {
      apply(model);
      return;
    }
    log.warn(
        "Official values model left for the next run, a limit check of its fund failed to apply"
            + " first: checkId={}, funds={}",
        model.id(),
        model.fundsAsTheCheckerReadsThem());
  }

  private Attempt apply(StoredCheck check) {
    try {
      notifier.decided(check, applier.apply(check));
      return Attempt.DECIDED;
    } catch (RuntimeException e) {
      log.error(
          "Official values not applied, retried on the next run: checkId={}, document={}, kind={}",
          check.id(),
          check.document(),
          check.kind(),
          e);
      notifier.failedToApply(check, e);
      return Attempt.FAILED;
    }
  }

  private enum Attempt {
    DECIDED,
    FAILED
  }
}
