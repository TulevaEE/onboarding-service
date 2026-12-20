package ee.tuleva.onboarding.investment.risk;

import static java.math.BigDecimal.valueOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SrriCalculatorTest {

  private static final String KEY = "EE3600109435";
  private static final LocalDate FIRST_MONDAY = LocalDate.of(2020, 1, 6);

  private final SrriCalculator calculator = new SrriCalculator();

  @Test
  void annualisesTheSampleStandardDeviationOfWeeklyReturns() {
    var navs = weeklyNavs(FIRST_MONDAY, List.of(100.0, 110.0, 99.0, 108.9, 108.9));
    var evalDate = weekEnd(FIRST_MONDAY.plusWeeks(3));

    var points = calculator.calculate(navs, evalDate, evalDate);

    var point = points.getFirst();
    assertThat(point.observationCount()).isEqualTo(3);
    assertThat(point.volatility().doubleValue()).isCloseTo(0.8326670, within(1e-6));
  }

  @Test
  void anEmptyPriceSeriesProducesNoReferencePoints() {
    assertThat(calculator.calculate(List.of(), FIRST_MONDAY, FIRST_MONDAY.plusWeeks(4))).isEmpty();
  }

  @Test
  void aSingleIncompleteWeekProducesNoReferencePoints() {
    var navs = List.of(nav(FIRST_MONDAY, 100.0), nav(FIRST_MONDAY.plusDays(2), 105.0));

    assertThat(calculator.calculate(navs, FIRST_MONDAY, FIRST_MONDAY.plusWeeks(4))).isEmpty();
  }

  @Test
  void doesNotComputeAReturnAcrossAMissingWeek() {
    var navs = new ArrayList<FundValue>();
    for (int week : List.of(0, 1, 2, 4, 5, 6)) {
      navs.add(nav(weekEnd(FIRST_MONDAY.plusWeeks(week)), 100.0 + week));
    }
    var evalDate = weekEnd(FIRST_MONDAY.plusWeeks(5));

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.observationCount()).isEqualTo(3);
  }

  @Test
  void aMissingNavWeekCostsOneReferencePointAndTwoWeeklyReturns() {
    var unbroken =
        weeklyNavs(
            FIRST_MONDAY, List.of(100.0, 101.0, 102.0, 103.0, 104.0, 105.0, 106.0, 107.0, 108.0));
    var missingWeek = weekEnd(FIRST_MONDAY.plusWeeks(4));
    var weekAfter = weekEnd(FIRST_MONDAY.plusWeeks(5));
    var broken = unbroken.stream().filter(nav -> !nav.date().equals(missingWeek)).toList();
    var from = unbroken.getFirst().date();
    var to = unbroken.getLast().date();

    var unbrokenPoints = calculator.calculate(unbroken, from, to);
    var brokenPoints = calculator.calculate(broken, from, to);

    assertThat(unbrokenPoints).extracting(ReferencePoint::date).contains(missingWeek, weekAfter);
    assertThat(brokenPoints)
        .extracting(ReferencePoint::date)
        .containsExactlyElementsOf(
            unbrokenPoints.stream()
                .map(ReferencePoint::date)
                .filter(date -> !date.equals(missingWeek))
                .toList());
    assertThat(observationCountOn(brokenPoints, weekAfter))
        .isEqualTo(observationCountOn(unbrokenPoints, weekAfter) - 2);
  }

  @Test
  void excludesNonPositiveNavs() {
    var navs =
        List.of(
            nav(weekEnd(FIRST_MONDAY), 100.0),
            nav(weekEnd(FIRST_MONDAY.plusWeeks(1)), 105.0),
            nav(weekEnd(FIRST_MONDAY.plusWeeks(2)), 0.0),
            nav(FIRST_MONDAY.plusWeeks(3), 200.0));

    var points = calculator.calculate(navs, FIRST_MONDAY, weekEnd(FIRST_MONDAY.plusWeeks(2)));

    assertThat(points).isEmpty();
  }

  @Test
  void usesTheLastNavOfEachWeek() {
    var navs =
        List.of(
            nav(FIRST_MONDAY, 100.0),
            nav(FIRST_MONDAY.plusDays(2), 105.0),
            nav(FIRST_MONDAY.plusWeeks(1), 200.0),
            nav(FIRST_MONDAY.plusWeeks(1).plusDays(3), 210.0),
            nav(FIRST_MONDAY.plusWeeks(2), 220.0),
            nav(FIRST_MONDAY.plusWeeks(2).plusDays(2), 231.0),
            nav(FIRST_MONDAY.plusWeeks(3), 999.0));
    var evalDate = FIRST_MONDAY.plusWeeks(2).plusDays(2);

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.observationCount()).isEqualTo(2);
    assertThat(point.volatility().doubleValue()).isCloseTo(4.5891, within(1e-3));
  }

  @Test
  void excludesTheCurrentIncompleteWeek() {
    var navs = weeklyNavs(FIRST_MONDAY, List.of(100.0, 110.0, 99.0, 108.9));
    navs.add(nav(FIRST_MONDAY.plusWeeks(4).plusDays(1), 500.0));

    var points = calculator.calculate(navs, FIRST_MONDAY, FIRST_MONDAY.plusWeeks(5));

    assertThat(points.stream().map(ReferencePoint::date))
        .doesNotContain(FIRST_MONDAY.plusWeeks(4).plusDays(1));
  }

  @Test
  void excludesReturnsAfterTheEvaluationDate() {
    var navs = weeklyNavs(FIRST_MONDAY, List.of(100.0, 105.0, 110.0, 120.0, 999.0));
    var earlierEvalDate = weekEnd(FIRST_MONDAY.plusWeeks(1));

    var points = calculator.calculate(navs, earlierEvalDate, earlierEvalDate);

    assertThat(points).isEmpty();
  }

  @Test
  void publishesNoClassButKeepsVolatilityWhenHistoryIsTooShort() {
    var navs = weeklyNavs(FIRST_MONDAY, List.of(100.0, 110.0, 99.0, 108.9, 108.9));
    var evalDate = weekEnd(FIRST_MONDAY.plusWeeks(3));

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.riskClass()).isNull();
    assertThat(point.volatility()).isPositive();
  }

  @Test
  void publishesAClassAtExactlyTheMinimumObservationCount() {
    var navs = seriesCoveringTheWindowWithExactlyMinimumObservations();
    var evalDate = navs.getLast().date().minusWeeks(1);

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.observationCount()).isEqualTo(200);
    assertThat(point.riskClass()).isNotNull();
  }

  @Test
  void publishesAClassOnceTheHistoryReachesBackFiveYears() {
    var navs = fiveYearsOfNavs(300);
    var evalDate = navs.getLast().date().minusWeeks(1);

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.riskClass()).isNotNull();
    assertThat(point.observationCount()).isGreaterThanOrEqualTo(200);
  }

  @Test
  void publishesNoClassWhileTheHistoryFallsShortOfFiveYearsEvenWithPlentyOfObservations() {
    var navs = fiveYearsOfNavs(250);
    var evalDate = navs.getLast().date().minusWeeks(1);

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.observationCount()).isGreaterThanOrEqualTo(200);
    assertThat((LocalDate) point.metrics().get("windowStart")).isBefore(navs.getFirst().date());
    assertThat(point.riskClass()).isNull();
    assertThat(point.volatility()).isPositive();
  }

  @Test
  void oneMissingWeekDoesNotBlankTheClassAndTheWindowStaysFiveCalendarYears() {
    var navs = fiveYearsOfNavs(300);
    var dropped = navs.get(150).date();
    navs.removeIf(value -> value.date().equals(dropped));
    var evalDate = navs.getLast().date().minusWeeks(1);

    var point = calculator.calculate(navs, evalDate, evalDate).getFirst();

    assertThat(point.riskClass()).isNotNull();
    assertThat(point.observationCount())
        .isEqualTo(
            calculator
                    .calculate(fiveYearsOfNavs(300), evalDate, evalDate)
                    .getFirst()
                    .observationCount()
                - 2);
    assertThat((LocalDate) point.metrics().get("windowStart")).isEqualTo(evalDate.minusYears(5));
  }

  private static List<FundValue> weeklyNavs(LocalDate firstMonday, List<Double> values) {
    var navs = new ArrayList<FundValue>();
    for (int i = 0; i < values.size(); i++) {
      navs.add(nav(weekEnd(firstMonday.plusWeeks(i)), values.get(i)));
    }
    return navs;
  }

  // 200 contiguous weeks reach back under four years, so they would be withheld for coverage
  // before the count was ever consulted. A gap in the middle clears coverage and still lands on
  // exactly 200 returns: weeks 1-99 give 99, weeks 161-261 give 101, and week 262 carries no
  // return of its own — it is there only so week 261 counts as a complete week.
  private static ArrayList<FundValue> seriesCoveringTheWindowWithExactlyMinimumObservations() {
    var navs = new ArrayList<FundValue>();
    var value = 1.0;
    for (int week = 0; week <= 262; week++) {
      value *= 1 + 0.01 * Math.sin(week);
      if (week <= 99 || week >= 160) {
        navs.add(nav(weekEnd(FIRST_MONDAY.plusWeeks(week)), value));
      }
    }
    return navs;
  }

  private static ArrayList<FundValue> fiveYearsOfNavs(int weeks) {
    var navs = new ArrayList<FundValue>();
    var value = 1.0;
    for (int i = 0; i < weeks; i++) {
      value *= 1 + 0.01 * Math.sin(i);
      navs.add(nav(weekEnd(FIRST_MONDAY.plusWeeks(i)), value));
    }
    return navs;
  }

  private static int observationCountOn(List<ReferencePoint> points, LocalDate date) {
    return points.stream()
        .filter(point -> point.date().equals(date))
        .findFirst()
        .orElseThrow()
        .observationCount();
  }

  private static LocalDate weekEnd(LocalDate monday) {
    return monday.plusDays(4);
  }

  private static FundValue nav(LocalDate date, double value) {
    return navForKey(KEY, date, value);
  }

  private static FundValue navForKey(String key, LocalDate date, double value) {
    return new FundValue(key, date, valueOf(value), "PENSIONIKESKUS", Instant.EPOCH);
  }
}
