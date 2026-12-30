package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.TWO;
import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class UnitBookingAttribution {

  private static final BigDecimal SEB_ROUNDS_LARGE_HOLDINGS_WITHIN_A_UNIT = ONE;

  private UnitBookingAttribution() {}

  static Map<Long, InPositionReport> of(
      List<FundFill> fills,
      Set<String> isinsWhoseHoldingChangeProvesNothing,
      Optional<Map<String, BigDecimal>> unitsTheDayBefore,
      Map<String, BigDecimal> unitsOnThePositionDate) {
    return fills.stream().collect(groupingBy(FundFill::isin)).entrySet().stream()
        .flatMap(
            isinFills -> {
              InPositionReport booking =
                  unitsTheDayBefore
                      .filter(
                          before ->
                              !isinsWhoseHoldingChangeProvesNothing.contains(isinFills.getKey()))
                      .filter(before -> allOnOneSide(isinFills.getValue()))
                      .filter(
                          before -> isinFills.getValue().stream().allMatch(FundFill::unitsAreKnown))
                      .map(
                          before ->
                              booking(
                                  change(before, unitsOnThePositionDate, isinFills.getKey()),
                                  isinFills.getValue().stream()
                                      .map(FundFill::unitChange)
                                      .reduce(ZERO, BigDecimal::add)))
                      .orElse(MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
              return isinFills.getValue().stream()
                  .map(fill -> Map.entry(fill.executionId(), booking));
            })
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private static boolean allOnOneSide(List<FundFill> fills) {
    return fills.stream().map(FundFill::side).distinct().count() == 1;
  }

  private static BigDecimal change(
      Map<String, BigDecimal> before, Map<String, BigDecimal> on, String isin) {
    return on.getOrDefault(isin, ZERO).subtract(before.getOrDefault(isin, ZERO));
  }

  private static InPositionReport booking(BigDecimal reportedChange, BigDecimal filled) {
    if (tooSmallToTellFromTheRounding(filled)) {
      return MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
    }
    if (withinTheRounding(reportedChange, filled)) {
      return SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
    }
    if (withinTheRounding(reportedChange, ZERO)) {
      return NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
    }
    return MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
  }

  private static boolean tooSmallToTellFromTheRounding(BigDecimal filled) {
    return filled.abs().compareTo(SEB_ROUNDS_LARGE_HOLDINGS_WITHIN_A_UNIT.multiply(TWO)) <= 0;
  }

  private static boolean withinTheRounding(BigDecimal units, BigDecimal other) {
    return units.subtract(other).abs().compareTo(SEB_ROUNDS_LARGE_HOLDINGS_WITHIN_A_UNIT) <= 0;
  }
}
