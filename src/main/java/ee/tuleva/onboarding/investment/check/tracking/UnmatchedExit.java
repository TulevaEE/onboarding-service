package ee.tuleva.onboarding.investment.check.tracking;

import static java.util.stream.Collectors.joining;

import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

record UnmatchedExit(
    String isin, @Nullable BigDecimal openingUnits, @Nullable BigDecimal listedSaleUnits)
    implements OpeningHoldingValuation {

  static String whyTheNavResidualWasNotEvaluated(List<UnmatchedExit> unmatchedExits) {
    if (unmatchedExits.isEmpty()) {
      return "begin-of-day holdings unavailable (gate skipped)";
    }
    return "a holding left the NAV report without a listed sale of all its units: "
        + unmatchedExits.stream().map(UnmatchedExit::describe).collect(joining("; "));
  }

  static String warningFor(TrackingDifferenceResult result) {
    if (result.unmatchedExits().isEmpty()) {
      return "";
    }
    return "\n  ⚠️ %s NAV residual not evaluated: %s"
        .formatted(result.fund(), whyTheNavResidualWasNotEvaluated(result.unmatchedExits()));
  }

  static String datedWarningFor(TrackingDifferenceResult result) {
    if (result.unmatchedExits().isEmpty()) {
      return "";
    }
    return "\n  ⚠️ %s %s NAV residual not evaluated: %s"
        .formatted(
            result.checkDate(),
            result.fund().getCode(),
            whyTheNavResidualWasNotEvaluated(result.unmatchedExits()));
  }

  String describe() {
    return "isin=%s, openingUnits=%s, listedSaleUnits=%s"
        .formatted(isin, units(openingUnits, "unknown"), units(listedSaleUnits, "none"));
  }

  private static String units(@Nullable BigDecimal units, String whenAbsent) {
    return units == null ? whenAbsent : units.stripTrailingZeros().toPlainString();
  }
}
