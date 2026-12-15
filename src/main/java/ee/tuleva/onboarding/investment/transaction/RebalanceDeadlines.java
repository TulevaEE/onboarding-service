package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.check.limit.HardPositionBreaches;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class RebalanceDeadlines {

  private static final int WORKING_DAYS_WITHIN_WHICH_THE_REBALANCE_FOLLOWS = 2;

  private final HardPositionBreaches hardPositionBreaches;
  private final EstonianCalendar estonianCalendar;

  RebalanceDeadline forTheBreachOf(TulevaFund fund, String isin, LocalDate markedOn) {
    LocalDate firstDetectedOn =
        hardPositionBreaches
            .firstCheckDateOfTheCurrentRun(fund, isin, markedOn)
            .map(this::dayItsCheckRuns)
            .filter(detectedOn -> detectedOn.isBefore(markedOn))
            .orElse(markedOn);
    return new RebalanceDeadline(
        firstDetectedOn,
        estonianCalendar.addBusinessDays(
            firstDetectedOn, WORKING_DAYS_WITHIN_WHICH_THE_REBALANCE_FOLLOWS));
  }

  private LocalDate dayItsCheckRuns(LocalDate checkDate) {
    return estonianCalendar.addBusinessDays(checkDate, 1);
  }
}
