package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Residual.AT_THRESHOLD;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Residual.BELOW_THRESHOLD;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Residual.UNCHECKED_HOLDING_LEFT_WITHOUT_A_LISTED_SALE;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Run.COMPLETED;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Run.FAILED;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Run.INCOMPLETE_PRICES;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHold.holdsTheReport;
import static ee.tuleva.onboarding.pipeline.PipelineStep.TRACKING_DIFFERENCE;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Check;
import ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Residual;
import ee.tuleva.onboarding.investment.check.tracking.NavReportHold.Run;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.savings.fund.nav.NavPublicationGate;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NavTrackingDifferenceGate implements NavPublicationGate {

  private final TrackingDifferenceService trackingDifferenceService;
  private final TrackingDifferenceNotifier trackingDifferenceNotifier;
  private final PipelineTracker pipelineTracker;

  @Override
  public Optional<String> check(TulevaFund fund, LocalDate navDate) {
    pipelineTracker.stepStarted(TRACKING_DIFFERENCE);
    try {
      var check = trackingDifferenceService.checkFund(fund, navDate);
      var results = check.results();
      if (results.isEmpty()) {
        trackingDifferenceNotifier.notifyCheckCouldNotRun(fund, navDate);
      } else {
        trackingDifferenceNotifier.notify(results, check.checksNotMeasured());
      }
      pipelineTracker.stepCompleted(TRACKING_DIFFERENCE);

      return hold(fund, navDate, COMPLETED, results);
    } catch (TrackingDifferenceService.IncompletePriceDataException e) {
      if (e.completedResults().isEmpty()) {
        trackingDifferenceNotifier.notifyCheckCouldNotRun(fund, navDate);
      } else {
        trackingDifferenceNotifier.notify(e.completedResults());
      }
      pipelineTracker.stepFailed(TRACKING_DIFFERENCE, e.getMessage());
      log.warn("TD gate incomplete price data, proceeding: fund={}, date={}", fund, navDate);
      return hold(fund, navDate, INCOMPLETE_PRICES, e.completedResults());
    } catch (Exception e) {
      trackingDifferenceNotifier.notifyCheckFailed(fund, navDate, FailureReason.of(e));
      pipelineTracker.stepFailed(TRACKING_DIFFERENCE, e.getMessage());
      log.warn("TD gate error, proceeding: fund={}, date={}", fund, navDate, e);
      return hold(fund, navDate, FAILED, List.of());
    }
  }

  private static Optional<String> hold(
      TulevaFund fund, LocalDate navDate, Run run, List<TrackingDifferenceResult> results) {
    var modelPortfolio = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).toList();
    var unmatchedExits = modelPortfolio.stream().flatMap(r -> r.unmatchedExits().stream()).toList();
    var breaches =
        modelPortfolio.stream().filter(TrackingDifferenceResult::navResidualBreach).toList();
    if (!holdsTheReport(new Check(run, residual(unmatchedExits, breaches)))) {
      return Optional.empty();
    }
    return Optional.of(
        unmatchedExits.isEmpty()
            ? breachReason(fund, navDate, breaches)
            : unmatchedExitReason(fund, navDate, unmatchedExits));
  }

  private static Residual residual(
      List<UnmatchedExit> unmatchedExits, List<TrackingDifferenceResult> breaches) {
    if (!unmatchedExits.isEmpty()) {
      return UNCHECKED_HOLDING_LEFT_WITHOUT_A_LISTED_SALE;
    }
    return breaches.isEmpty() ? BELOW_THRESHOLD : AT_THRESHOLD;
  }

  private static String unmatchedExitReason(
      TulevaFund fund, LocalDate navDate, List<UnmatchedExit> unmatchedExits) {
    return """
        Holding left the NAV report without a listed sale: fund=%s, date=%s, %s
        The NAV residual cannot be checked: the holding is gone from the NAV, but the custodian's trade list has no sale of all its units since the previous NAV date.
        Check the SEB custodian report for the missing line, or wait for the trade list; then release or recalculate."""
        .formatted(
            fund.getCode(),
            navDate,
            unmatchedExits.stream().map(UnmatchedExit::describe).collect(joining("; ")));
  }

  private static String breachReason(
      TulevaFund fund, LocalDate navDate, List<TrackingDifferenceResult> breaches) {
    var details =
        breaches.stream()
            .map(
                r -> {
                  var navResidual = requireNonNull(r.navResidual());
                  var implied = requireNonNull(r.bodImpliedFundReturn());
                  return "%s navResidual=%s (fund=%s, implied=%s, TD=%s)"
                      .formatted(
                          r.checkType(),
                          navResidual.toPlainString(),
                          r.fundReturn().toPlainString(),
                          implied.toPlainString(),
                          r.trackingDifference().toPlainString());
                })
            .collect(joining("; "));
    return "TD breach: fund=%s, date=%s, %s".formatted(fund.getCode(), navDate, details);
  }
}
