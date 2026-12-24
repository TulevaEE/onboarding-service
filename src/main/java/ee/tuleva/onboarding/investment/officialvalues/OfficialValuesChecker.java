package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DECISION_REFERENCE_MISSING;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.PR_MISSING;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.UNPARSEABLE;
import static java.util.function.Function.identity;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OfficialValuesChecker {

  private final PositionLimitValues positionLimits;
  private final FundLimitValues fundLimits;
  private final ModelPortfolioValues modelPortfolio;

  static final int PARSE_ERROR_SHOWN_CHARACTERS = 1000;

  Outcome check(OfficialValuesCheckRequest request) {
    return check(request, CheckMoment.WHEN_CHECKED);
  }

  Outcome checkBeforeApplying(OfficialValuesCheckRequest request) {
    return check(request, CheckMoment.WHEN_APPLIED);
  }

  private Outcome check(OfficialValuesCheckRequest request, CheckMoment moment) {
    if (request.isUnparseable()) {
      return new Outcome(List.of(unparseable(request)), List.of());
    }
    var outcome =
        switch (request.kind()) {
          case POSITION_LIMIT -> positionLimits.check(request);
          case FUND_LIMIT -> fundLimits.check(request);
          case MODEL_PORTFOLIO -> modelPortfolio.check(request, moment);
        };
    var reasons = Stream.concat(sourceReasons(request), outcome.reasons().stream()).toList();
    return new Outcome(reasons, outcome.differences());
  }

  private static Reason unparseable(OfficialValuesCheckRequest request) {
    String error = String.valueOf(request.parseError()).strip();
    String shown =
        error.length() > PARSE_ERROR_SHOWN_CHARACTERS
            ? error.substring(0, PARSE_ERROR_SHOWN_CHARACTERS - 1) + "…"
            : error;
    return new Reason(UNPARSEABLE, null, null, shown);
  }

  private static Stream<Reason> sourceReasons(OfficialValuesCheckRequest request) {
    return Stream.of(
            missing(request.pr(), new Reason(PR_MISSING)),
            missing(request.protokoll(), new Reason(DECISION_REFERENCE_MISSING)))
        .flatMap(identity());
  }

  private static Stream<Reason> missing(@Nullable String reference, Reason reason) {
    return reference == null || reference.isBlank() ? Stream.of(reason) : Stream.empty();
  }
}
