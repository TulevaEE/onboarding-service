package ee.tuleva.onboarding.deadline;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class MandateDeadlinesService {

  private final Clock estonianClock;
  private final PublicHolidays publicHolidays;

  public MandateDeadlines getDeadlines() {
    return new MandateDeadlines(estonianClock, publicHolidays, Instant.now(estonianClock));
  }

  public MandateDeadlines getDeadlines(Instant applicationDate) {
    return new MandateDeadlines(estonianClock, publicHolidays, applicationDate);
  }

  public LocalDate getCurrentPeriodStartDate() {
    return getDeadlines().getCurrentPeriodStartDate();
  }

  public LocalDate getEarlyWithdrawalCancellationDeadline(LocalDate applicationDate) {
    return getDeadlines(applicationDate.atStartOfDay(estonianClock.getZone()).toInstant())
        .getEarlyWithdrawalCancellationDeadline()
        .atZone(estonianClock.getZone())
        .toLocalDate();
  }

  public LocalDate getTransferMandateCancellationDeadline(LocalDate applicationDate) {
    return getDeadlines(applicationDate.atStartOfDay(estonianClock.getZone()).toInstant())
        .getTransferMandateCancellationDeadline()
        .atZone(estonianClock.getZone())
        .toLocalDate();
  }

  public boolean canStillCancelTransferMandate(LocalDate applicationDate) {
    return !getTransferMandateCancellationDeadline(applicationDate)
        .isBefore(LocalDate.now(estonianClock));
  }

  public LocalDate getPeriodStartDate(LocalDate date) {
    return getDeadlines(date.atStartOfDay(estonianClock.getZone()).toInstant())
        .getCurrentPeriodStartDate();
  }
}
