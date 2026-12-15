package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.BreachMarks.FIRST_DETECTED_ON;
import static ee.tuleva.onboarding.investment.transaction.BreachMarks.REAL_BREACH_MARKED;
import static java.util.Comparator.naturalOrder;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.check.limit.HardPositionBreaches;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class RebalanceDeadlines {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final int WORKING_DAYS_WITHIN_WHICH_THE_REBALANCE_FOLLOWS = 2;

  private final HardPositionBreaches hardPositionBreaches;
  private final TransactionAuditEventRepository auditEventRepository;
  private final EstonianCalendar estonianCalendar;

  RebalanceDeadline forTheBreachOf(TulevaFund fund, String isin, LocalDate markedOn) {
    LocalDate firstDetectedOn =
        Stream.of(
                detectedByTheDailyCheck(fund, isin, markedOn),
                detectedAtAnEarlierMark(fund, isin, markedOn))
            .flatMap(Optional::stream)
            .filter(detectedOn -> detectedOn.isBefore(markedOn))
            .min(naturalOrder())
            .orElse(markedOn);
    return new RebalanceDeadline(
        firstDetectedOn,
        estonianCalendar.addBusinessDays(
            firstDetectedOn, WORKING_DAYS_WITHIN_WHICH_THE_REBALANCE_FOLLOWS));
  }

  private Optional<LocalDate> detectedByTheDailyCheck(
      TulevaFund fund, String isin, LocalDate markedOn) {
    return hardPositionBreaches
        .firstCheckDateOfTheCurrentRun(fund, isin, markedOn)
        .map(this::dayItsCheckRuns);
  }

  private Optional<LocalDate> detectedAtAnEarlierMark(
      TulevaFund fund, String isin, LocalDate markedOn) {
    return auditEventRepository
        .findByBatchFundAndEventTypeOrderByIdDesc(fund, REAL_BREACH_MARKED)
        .stream()
        .filter(mark -> isin.equals(mark.getPayload().get("isin")))
        .findFirst()
        .filter(
            mark -> !hardPositionBreaches.clearedInACheckBetween(fund, isin, dayOf(mark), markedOn))
        .map(mark -> LocalDate.parse(String.valueOf(mark.getPayload().get(FIRST_DETECTED_ON))));
  }

  private LocalDate dayItsCheckRuns(LocalDate checkDate) {
    return estonianCalendar.addBusinessDays(checkDate, 1);
  }

  private static LocalDate dayOf(TransactionAuditEvent mark) {
    return LocalDate.ofInstant(requireNonNull(mark.getCreatedAt()), TALLINN);
  }
}
