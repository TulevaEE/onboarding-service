package ee.tuleva.onboarding.deadline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull; // Added for basic check

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class MandateDeadlinesServiceTest {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private final Instant fixedTime = Instant.parse("2021-03-11T10:00:00Z");
  private Clock clock;
  private PublicHolidays publicHolidays;
  private MandateDeadlinesService service;

  @BeforeEach
  void setup() {
    clock = Clock.fixed(fixedTime, ESTONIAN_ZONE);
    publicHolidays = new PublicHolidays();
    service = new MandateDeadlinesService(clock, publicHolidays);
  }

  @Test
  void canGetMandateDeadlines_usesCurrentTimeFromClock() {
    MandateDeadlines deadlines = service.getDeadlines();

    assertNotNull(deadlines);
    // March 31, 2021 23:59:59 Estonian time (EEST = UTC+3) = 20:59:59 UTC
    assertEquals(Instant.parse("2021-03-31T20:59:59.999999999Z"), deadlines.getPeriodEnding());
    assertEquals(
        Instant.parse("2021-03-31T20:59:59.999999999Z"),
        deadlines.getTransferMandateCancellationDeadline());
    assertEquals(LocalDate.parse("2021-05-03"), deadlines.getTransferMandateFulfillmentDate());
    // July 31, 2021 23:59:59 Estonian time (EEST = UTC+3) = 20:59:59 UTC
    assertEquals(
        Instant.parse("2021-07-31T20:59:59.999999999Z"),
        deadlines.getEarlyWithdrawalCancellationDeadline());
    assertEquals(LocalDate.parse("2021-09-01"), deadlines.getEarlyWithdrawalFulfillmentDate());
    // March 31, 2021 23:59:59 Estonian time (EEST = UTC+3) = 20:59:59 UTC
    assertEquals(
        Instant.parse("2021-03-31T20:59:59.999999999Z"),
        deadlines.getWithdrawalCancellationDeadline());
    assertEquals(LocalDate.parse("2021-04-16"), deadlines.getWithdrawalFulfillmentDate());
  }

  @Test
  void canGetMandateDeadlines_withSpecificApplicationDate() {
    Instant specificApplicationDate = Instant.parse("2021-03-11T10:00:00Z");
    MandateDeadlines deadlines = service.getDeadlines(specificApplicationDate);

    assertNotNull(deadlines);
    // March 31, 2021 23:59:59 Estonian time (EEST = UTC+3) = 20:59:59 UTC
    assertEquals(Instant.parse("2021-03-31T20:59:59.999999999Z"), deadlines.getPeriodEnding());
    assertEquals(
        Instant.parse("2021-03-31T20:59:59.999999999Z"),
        deadlines.getTransferMandateCancellationDeadline());
    assertEquals(LocalDate.parse("2021-05-03"), deadlines.getTransferMandateFulfillmentDate());
    // July 31, 2021 23:59:59 Estonian time (EEST = UTC+3) = 20:59:59 UTC
    assertEquals(
        Instant.parse("2021-07-31T20:59:59.999999999Z"),
        deadlines.getEarlyWithdrawalCancellationDeadline());
    assertEquals(LocalDate.parse("2021-09-01"), deadlines.getEarlyWithdrawalFulfillmentDate());
    // March 31, 2021 23:59:59 Estonian time (EEST = UTC+3) = 20:59:59 UTC
    assertEquals(
        Instant.parse("2021-03-31T20:59:59.999999999Z"),
        deadlines.getWithdrawalCancellationDeadline());
    assertEquals(LocalDate.parse("2021-04-16"), deadlines.getWithdrawalFulfillmentDate());
  }

  @Test
  void canGetCurrentPeriodStartDate() {
    LocalDate expectedCurrentPeriodStart = LocalDate.parse("2020-12-01");
    assertEquals(expectedCurrentPeriodStart, service.getCurrentPeriodStartDate());
  }

  @Test
  void canGetEarlyWithdrawalCancellationDeadline() {
    assertEquals(
        LocalDate.parse("2021-07-31"),
        service.getEarlyWithdrawalCancellationDeadline(LocalDate.parse("2021-03-06")));
    assertEquals(
        LocalDate.parse("2021-07-31"),
        service.getEarlyWithdrawalCancellationDeadline(LocalDate.parse("2021-03-31")));
    assertEquals(
        LocalDate.parse("2021-11-30"),
        service.getEarlyWithdrawalCancellationDeadline(LocalDate.parse("2021-04-01")));
    assertEquals(
        LocalDate.parse("2022-03-31"),
        service.getEarlyWithdrawalCancellationDeadline(LocalDate.parse("2021-08-15")));
  }

  @Test
  void canGetTransferMandateCancellationDeadline() {
    assertThat(service.getTransferMandateCancellationDeadline(LocalDate.parse("2021-03-06")))
        .isEqualTo(LocalDate.parse("2021-03-31"));
    assertThat(service.getTransferMandateCancellationDeadline(LocalDate.parse("2021-03-31")))
        .isEqualTo(LocalDate.parse("2021-03-31"));
    assertThat(service.getTransferMandateCancellationDeadline(LocalDate.parse("2021-04-01")))
        .isEqualTo(LocalDate.parse("2021-07-31"));
    assertThat(service.getTransferMandateCancellationDeadline(LocalDate.parse("2021-08-15")))
        .isEqualTo(LocalDate.parse("2021-11-30"));
    assertThat(service.getTransferMandateCancellationDeadline(LocalDate.parse("2021-12-01")))
        .isEqualTo(LocalDate.parse("2022-03-31"));
  }

  @Test
  void transferMandateCanBeCancelledDuringItsPeriod() {
    assertThat(service.canStillCancelTransferMandate(LocalDate.parse("2020-12-01"))).isTrue();
  }

  @Test
  void transferMandateCannotBeCancelledAfterItsPeriodHasEnded() {
    assertThat(service.canStillCancelTransferMandate(LocalDate.parse("2020-08-01"))).isFalse();
  }

  @Test
  void transferMandateCanBeCancelledUntilMidnightOfTheDeadline() {
    var lastEvening = serviceAt("2021-03-31T20:00:00Z");
    var firstNight = serviceAt("2021-03-31T21:30:00Z");

    assertThat(lastEvening.canStillCancelTransferMandate(LocalDate.parse("2020-12-01"))).isTrue();
    assertThat(firstNight.canStillCancelTransferMandate(LocalDate.parse("2020-12-01"))).isFalse();
  }

  @Test
  void canGetPeriodStartDateForSpecificDate() {
    LocalDate dateInMidPeriod = LocalDate.parse("2021-05-15");
    LocalDate expectedPeriodStart = LocalDate.parse("2021-04-01");
    assertEquals(expectedPeriodStart, service.getPeriodStartDate(dateInMidPeriod));

    LocalDate lastDayOfPeriod = LocalDate.parse("2021-07-31");
    assertEquals(expectedPeriodStart, service.getPeriodStartDate(lastDayOfPeriod));

    LocalDate firstDayOfNewPeriod = LocalDate.parse("2021-08-01");
    LocalDate newPeriodStart = LocalDate.parse("2021-08-01");
    assertEquals(newPeriodStart, service.getPeriodStartDate(firstDayOfNewPeriod));
  }

  private MandateDeadlinesService serviceAt(String instant) {
    return new MandateDeadlinesService(
        Clock.fixed(Instant.parse(instant), ESTONIAN_ZONE), publicHolidays);
  }
}
