package ee.tuleva.onboarding.investment.epis;

import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PevaRavaLimitCalendarTest {

  private final PevaRavaLimitCalendar calendar = new PevaRavaLimitCalendar(new PublicHolidays());

  @Test
  void januaryExecution_noticeDayIsSevenWorkingDaysEarlierSkippingTheChristmasHolidays() {
    assertThat(calendar.datesFor(LocalDate.of(2027, 1, 4)))
        .isEqualTo(
            new PevaRavaLimitDates(
                LocalDate.of(2027, 1, 4),
                LocalDate.of(2026, 12, 18),
                LocalDate.of(2026, 12, 21),
                LocalDate.of(2026, 12, 31),
                LocalDate.of(2027, 1, 5),
                LocalDate.of(2026, 12, 15)));
  }

  @Test
  void mayExecution_deadlineIsTheLastWorkingDayBeforeAndRavaIsPaidTheNextWorkingDay() {
    assertThat(calendar.datesFor(LocalDate.of(2027, 5, 3)))
        .isEqualTo(
            new PevaRavaLimitDates(
                LocalDate.of(2027, 5, 3),
                LocalDate.of(2027, 4, 21),
                LocalDate.of(2027, 4, 22),
                LocalDate.of(2027, 4, 30),
                LocalDate.of(2027, 5, 4),
                LocalDate.of(2027, 4, 15)));
  }

  @Test
  void septemberExecution_warningDaySkipsTheRestorationOfIndependenceDay() {
    assertThat(calendar.datesFor(LocalDate.of(2027, 9, 1)))
        .isEqualTo(
            new PevaRavaLimitDates(
                LocalDate.of(2027, 9, 1),
                LocalDate.of(2027, 8, 19),
                LocalDate.of(2027, 8, 23),
                LocalDate.of(2027, 8, 31),
                LocalDate.of(2027, 9, 2),
                LocalDate.of(2027, 8, 15)));
  }
}
