package ee.tuleva.onboarding.investment.epis;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PevaRavaLimitCalendar {

  private static final int SEB_LIMIT_NOTICE_WORKING_DAYS_BEFORE_EXECUTION = 7;
  private static final int REPORTS_FRESH_FROM_DAY_OF_THE_MONTH_BEFORE_EXECUTION = 15;

  private final PublicHolidays publicHolidays;

  public PevaRavaLimitDates datesFor(LocalDate executionDate) {
    LocalDate noticeDay = workingDaysBefore(executionDate);
    return new PevaRavaLimitDates(
        executionDate,
        publicHolidays.previousWorkingDay(noticeDay),
        noticeDay,
        publicHolidays.previousWorkingDay(executionDate),
        publicHolidays.nextWorkingDay(executionDate),
        YearMonth.from(executionDate)
            .minusMonths(1)
            .atDay(REPORTS_FRESH_FROM_DAY_OF_THE_MONTH_BEFORE_EXECUTION));
  }

  private LocalDate workingDaysBefore(LocalDate executionDate) {
    return Stream.iterate(executionDate, publicHolidays::previousWorkingDay)
        .skip(SEB_LIMIT_NOTICE_WORKING_DAYS_BEFORE_EXECUTION)
        .findFirst()
        .orElseThrow();
  }
}
