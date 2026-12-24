package ee.tuleva.onboarding.analytics.transaction.unitowner;

import static ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerFixture.PERSON_ID_1;
import static ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerFixture.entityBuilder;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

@DataJpaTest
@Import(UnitOwnerSnapshotFreshnessCheckIntegrationTest.SixInTheMorningInTallinn.class)
class UnitOwnerSnapshotFreshnessCheckIntegrationTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
  private static final Duration TEN_MINUTE_SYNC_PLUS_ITS_FIFTEEN_MINUTE_EPIS_TIMEOUT =
      Duration.ofMinutes(25);

  @TestConfiguration
  static class SixInTheMorningInTallinn {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-12-08T04:00:00Z"), ZoneId.of("Europe/Tallinn"));
    }

    @Bean
    UnitOwnerSnapshotFreshnessCheck freshnessCheck(UnitOwnerRepository repository, Clock clock) {
      return new UnitOwnerSnapshotFreshnessCheck(repository, clock);
    }
  }

  @Autowired UnitOwnerRepository repository;
  @Autowired UnitOwnerSnapshotFreshnessCheck freshnessCheck;

  private final Logger logger =
      (Logger) LoggerFactory.getLogger(UnitOwnerSnapshotFreshnessCheck.class);
  private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

  @BeforeEach
  void captureLogs() {
    repository.deleteAll();
    logAppender.start();
    logger.addAppender(logAppender);
  }

  @AfterEach
  void releaseLogs() {
    logger.detachAppender(logAppender);
  }

  @Test
  void alertsWhenTodaysSnapshotHasNotArrived() {
    saveSnapshot(TODAY.minusDays(5));

    freshnessCheck.alertWhenTodaysSnapshotIsMissing();

    assertThat(errors()).hasSize(1);
  }

  @Test
  void alertsWhenNoSnapshotHasEverArrived() {
    freshnessCheck.alertWhenTodaysSnapshotIsMissing();

    assertThat(errors()).hasSize(1);
  }

  @Test
  void staysQuietOnceTodaysSnapshotHasArrived() {
    saveSnapshot(TODAY.minusDays(5));
    saveSnapshot(TODAY);

    freshnessCheck.alertWhenTodaysSnapshotIsMissing();

    assertThat(errors()).isEmpty();
  }

  @Test
  void runsLongAfterTheSnapshotSyncHasUsuallyFinished() throws NoSuchMethodException {
    Scheduled sync =
        ScheduledUnitOwnerSynchronizationJob.class
            .getMethod("runDailySync")
            .getAnnotation(Scheduled.class);
    Scheduled check =
        UnitOwnerSnapshotFreshnessCheck.class
            .getMethod("alertWhenTodaysSnapshotIsMissing")
            .getAnnotation(Scheduled.class);
    ZonedDateTime midnight = TODAY.atStartOfDay(ZoneId.of(sync.zone()));

    ZonedDateTime syncStarts = CronExpression.parse(sync.cron()).next(midnight);
    ZonedDateTime checkRuns =
        CronExpression.parse(check.cron())
            .next(midnight.withZoneSameInstant(ZoneId.of(check.zone())));

    assertThat(Duration.between(syncStarts, checkRuns))
        .isGreaterThanOrEqualTo(
            TEN_MINUTE_SYNC_PLUS_ITS_FIFTEEN_MINUTE_EPIS_TIMEOUT.multipliedBy(2));
  }

  private void saveSnapshot(LocalDate snapshotDate) {
    repository.save(entityBuilder(PERSON_ID_1, snapshotDate, snapshotDate.atTime(4, 31)).build());
  }

  private List<ILoggingEvent> errors() {
    return logAppender.list.stream().filter(event -> event.getLevel() == Level.ERROR).toList();
  }
}
