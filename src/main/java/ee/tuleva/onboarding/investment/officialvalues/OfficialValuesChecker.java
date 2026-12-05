package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DECISION_REFERENCE_MISSING;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.PR_MISSING;
import static java.util.function.Function.identity;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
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

  Outcome check(OfficialValuesCheckRequest request) {
    var outcome =
        switch (request.kind()) {
          case POSITION_LIMIT -> positionLimits.check(request);
          case FUND_LIMIT -> fundLimits.check(request);
          case MODEL_PORTFOLIO -> modelPortfolio.check(request);
        };
    var reasons = Stream.concat(sourceReasons(request), outcome.reasons().stream()).toList();
    return new Outcome(reasons, outcome.differences());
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
