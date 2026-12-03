package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.fees.instrument.AccrualMethod.DAILY_HOLDING;
import static ee.tuleva.onboarding.investment.fees.instrument.AccrualMethod.MONTH_END_HOLDING_30_360;
import static ee.tuleva.onboarding.investment.fees.instrument.AccrualMethod.MONTH_END_HOLDING_ACT_365;
import static ee.tuleva.onboarding.investment.fees.instrument.AccrualMethod.usdPerEurRateOf;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsBasis.SETTLED;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsBasis.TRADE_DATE;
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.ECB_REFERENCE;
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.LONDON_1600;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

class AccrualMethodTest {

  private static final BigDecimal HOLDING_VALUE = new BigDecimal("1000000.00");
  private static final BigDecimal ANNUAL_RATE = new BigDecimal("0.0005");

  @Test
  void theDailyHoldingDividesTheYearsRateByTheDaysOfTheCalendarYear() {
    assertThat(DAILY_HOLDING.dailyAmount(HOLDING_VALUE, ANNUAL_RATE, LocalDate.of(2026, 11, 24)))
        .isEqualByComparingTo("1.3698630137");
  }

  @Test
  void theDailyHoldingDividesByThreeHundredSixtySixInALeapYear() {
    assertThat(DAILY_HOLDING.dailyAmount(HOLDING_VALUE, ANNUAL_RATE, LocalDate.of(2028, 2, 29)))
        .isEqualByComparingTo("1.3661202186");
  }

  @Test
  void theMonthEndHoldingAtThirty360SpreadsThirtyThreeHundredSixtiethsOfTheRateOverTheMonthsDays() {
    assertThat(
            MONTH_END_HOLDING_30_360.dailyAmount(
                HOLDING_VALUE, ANNUAL_RATE, LocalDate.of(2026, 11, 24)))
        .isEqualByComparingTo("1.3888888889");
  }

  @Test
  void theMonthEndHoldingAtThirty360AddsUpToATwelfthOfTheRateInFebruaryToo() {
    var february = YearMonth.of(2026, 2);

    var monthTotal =
        february
            .atDay(1)
            .datesUntil(february.plusMonths(1).atDay(1))
            .map(day -> MONTH_END_HOLDING_30_360.dailyAmount(HOLDING_VALUE, ANNUAL_RATE, day))
            .reduce(ZERO, BigDecimal::add);

    assertThat(monthTotal).isEqualByComparingTo("41.6666666668");
  }

  @Test
  void theMonthEndHoldingAtActual365DividesTheYearsRateByThreeHundredSixtyFive() {
    assertThat(
            MONTH_END_HOLDING_ACT_365.dailyAmount(
                HOLDING_VALUE, ANNUAL_RATE, LocalDate.of(2026, 11, 24)))
        .isEqualByComparingTo("1.3698630137");
  }

  @Test
  void theMonthEndHoldingAtActual365DividesByThreeHundredSixtyFiveInALeapYearToo() {
    assertThat(
            MONTH_END_HOLDING_ACT_365.dailyAmount(
                HOLDING_VALUE, ANNUAL_RATE, LocalDate.of(2028, 2, 29)))
        .isEqualByComparingTo("1.3698630137");
  }

  @Test
  void theMonthEndHoldingAtActual365AddsUpToTheMonthsDaysOverThreeHundredSixtyFive() {
    var september = YearMonth.of(2026, 9);

    var monthTotal =
        september
            .atDay(1)
            .datesUntil(september.plusMonths(1).atDay(1))
            .map(day -> MONTH_END_HOLDING_ACT_365.dailyAmount(HOLDING_VALUE, ANNUAL_RATE, day))
            .reduce(ZERO, BigDecimal::add);

    assertThat(monthTotal).isEqualByComparingTo("41.0958904110");
  }

  @Test
  void aZeroRateAccruesNothing() {
    assertThat(DAILY_HOLDING.dailyAmount(HOLDING_VALUE, ZERO, LocalDate.of(2026, 11, 24)))
        .isEqualByComparingTo(ZERO);
  }

  @Test
  void theDailyHoldingCountsTradeDateUnitsAndThePeriodEndMethodsSettledUnits() {
    assertThat(UnitsBasis.of(DAILY_HOLDING)).isEqualTo(TRADE_DATE);
    assertThat(UnitsBasis.of(MONTH_END_HOLDING_30_360)).isEqualTo(SETTLED);
    assertThat(UnitsBasis.of(MONTH_END_HOLDING_ACT_365)).isEqualTo(SETTLED);
  }

  @Test
  void theMonthEndHoldingAtActual365ConvertsDollarNavsAtTheEcbRateAndTheOthersAtTheLondonRate() {
    assertThat(usdPerEurRateOf(DAILY_HOLDING)).isEqualTo(LONDON_1600);
    assertThat(usdPerEurRateOf(MONTH_END_HOLDING_30_360)).isEqualTo(LONDON_1600);
    assertThat(usdPerEurRateOf(MONTH_END_HOLDING_ACT_365)).isEqualTo(ECB_REFERENCE);
  }
}
