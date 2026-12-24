package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.savings.fund.nav.NavReleaseState.SENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.BIG_DECIMAL;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "SPRING_PROFILES_ACTIVE", matches = ".*(pg|ci).*")
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=6")
@Import({
  NavReleaseService.class,
  NavCalendar.class,
  PublicHolidays.class,
  SavingsFundPublicNav.class,
  JdbcFundValueRepository.class,
  NavReleaseLockingIT.LongAfterTheNavDate.class
})
class NavReleaseLockingIT {

  @TestConfiguration
  static class LongAfterTheNavDate {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2031-04-01T10:00:00Z"), ZoneId.of("Europe/Tallinn"));
    }
  }

  private static final LocalDate NAV_DATE = LocalDate.of(2031, 3, 14);
  private static final String APPROVED_NAV = "1.20000";
  private static final String APPROVED_AUM = "900000000.00";
  private static final int SECONDS_TO_REACH_A_LOCK = 30;

  @Autowired private NavReportRepository navReportRepository;
  @Autowired private NavReleaseService navReleaseService;
  @Autowired private DataSource dataSource;
  @Autowired private JdbcFundValueRepository fundValues;

  @MockitoBean private NavReportEmailSender navReportEmailSender;
  @MockitoBean private OperationsNotificationService notificationService;

  private final ExecutorService executor = Executors.newFixedThreadPool(2);

  @AfterEach
  void removeTheCommittedRows() throws InterruptedException {
    executor.shutdownNow();
    assertThat(executor.awaitTermination(SECONDS_TO_REACH_A_LOCK, SECONDS)).isTrue();
    Stream.of(TUK75, TKF100)
        .forEach(
            fund ->
                navReportRepository.deleteAll(
                    navReportRepository.findByFundCodeAndNavDateOrderById(
                        fund.getCode(), NAV_DATE)));
    JdbcClient.create(dataSource)
        .sql("DELETE FROM index_values WHERE date = :date AND key IN (:keys)")
        .param("date", NAV_DATE)
        .param("keys", List.of(TKF100.getIsin(), TKF100.getAumKey()))
        .update();
  }

  @Test
  void aReleaseWaitingForAReplacementWithTheApprovedValues_sendsAndStampsTheReplacementsRows()
      throws Exception {
    committedCalculation(TUK75, APPROVED_NAV, APPROVED_AUM);
    var replacement = UUID.randomUUID();
    given(navReportEmailSender.send(anyList(), eq(TUK75), eq(NAV_DATE), any())).willReturn(true);

    var outcome = releaseWhileAReplacementHoldsTheDate(replacement, APPROVED_NAV, APPROVED_AUM);

    outcome.replacement().get(SECONDS_TO_REACH_A_LOCK, SECONDS);
    assertThat(outcome.release().get(SECONDS_TO_REACH_A_LOCK, SECONDS))
        .usingRecursiveComparison()
        .ignoringFields("previousSentNavDate", "previousSentNavPerUnit")
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(sentToSeb(replacement));
    then(navReportEmailSender)
        .should()
        .send(argThat(rows -> allOf(rows, replacement)), eq(TUK75), eq(NAV_DATE), any());
    then(navReportEmailSender).shouldHaveNoMoreInteractions();
    assertThat(calculationsOfTheDate(TUK75)).containsExactly(replacement);
    assertThat(navReportRepository.existsByCalculationIdAndPublishedAtIsNotNull(replacement))
        .isTrue();
  }

  @Test
  void aReleaseWaitingForAReplacementWithOtherValues_isRefusedAndSendsNothing() throws Exception {
    committedCalculation(TUK75, APPROVED_NAV, APPROVED_AUM);
    var replacement = UUID.randomUUID();

    var outcome = releaseWhileAReplacementHoldsTheDate(replacement, "1.21000", "907500000.00");

    outcome.replacement().get(SECONDS_TO_REACH_A_LOCK, SECONDS);
    assertThat(outcome.release())
        .failsWithin(SECONDS_TO_REACH_A_LOCK, SECONDS)
        .withThrowableOfType(ExecutionException.class)
        .withCauseInstanceOf(NavReleaseRefusedException.class);
    then(navReportEmailSender).shouldHaveNoInteractions();
    assertThat(calculationsOfTheDate(TUK75)).containsExactly(replacement);
    assertThat(navReportRepository.findPublishedNavPerUnit(NAV_DATE, TUK75.getCode(), "NAV"))
        .isEmpty();
  }

  @Test
  void aReplacementWaitsForTheReleaseInProgress_andLeavesTheNavSebReceivedStamped()
      throws Exception {
    var held = committedCalculation(TUK75, APPROVED_NAV, APPROVED_AUM);
    var releaseIsSending = new CountDownLatch(1);
    var sebAccepts = new CountDownLatch(1);
    given(navReportEmailSender.send(anyList(), eq(TUK75), eq(NAV_DATE), any()))
        .willAnswer(
            invocation -> {
              releaseIsSending.countDown();
              return sebAccepts.await(SECONDS_TO_REACH_A_LOCK, SECONDS);
            });
    Future<NavReleaseStatus> release =
        executor.submit(() -> navReleaseService.release(TUK75, NAV_DATE, approval()));
    assertThat(releaseIsSending.await(SECONDS_TO_REACH_A_LOCK, SECONDS)).isTrue();

    var replacementId = UUID.randomUUID();
    Future<?> replacement =
        executor.submit(() -> replace(TUK75, replacementId, "1.21000", "907500000.00"));
    awaitEveryRunningTaskWaitingForALock(replacement);
    var replacementFinishedWhileTheReleaseWasSending = replacement.isDone();
    sebAccepts.countDown();

    assertThat(release.get(SECONDS_TO_REACH_A_LOCK, SECONDS))
        .usingRecursiveComparison()
        .ignoringFields("previousSentNavDate", "previousSentNavPerUnit")
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(sentToSeb(held));
    replacement.get(SECONDS_TO_REACH_A_LOCK, SECONDS);
    assertThat(replacementFinishedWhileTheReleaseWasSending).isFalse();
    assertThat(navReportRepository.findPublishedNavPerUnit(NAV_DATE, TUK75.getCode(), "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo(APPROVED_NAV);
    assertThat(calculationsOfTheDate(TUK75)).containsExactly(held, replacementId);
    then(navReportEmailSender)
        .should()
        .send(argThat(rows -> allOf(rows, held)), eq(TUK75), eq(NAV_DATE), any());
  }

  @Test
  void aTkf100ReleaseKeepsTheDateLockedThroughItsSebEmail_whileItsPublicNavIsAlreadyCommitted()
      throws Exception {
    var held = committedCalculation(TKF100, APPROVED_NAV, APPROVED_AUM);
    var releaseIsSending = new CountDownLatch(1);
    var sebAccepts = new CountDownLatch(1);
    given(navReportEmailSender.send(anyList(), eq(TKF100), eq(NAV_DATE), any()))
        .willAnswer(
            invocation -> {
              releaseIsSending.countDown();
              return sebAccepts.await(SECONDS_TO_REACH_A_LOCK, SECONDS);
            });
    Future<NavReleaseStatus> release =
        executor.submit(() -> navReleaseService.release(TKF100, NAV_DATE, approval()));
    assertThat(releaseIsSending.await(SECONDS_TO_REACH_A_LOCK, SECONDS)).isTrue();

    var replacementId = UUID.randomUUID();
    Future<?> replacement =
        executor.submit(() -> replace(TKF100, replacementId, "1.21000", "907500000.00"));
    awaitEveryRunningTaskWaitingForALock(replacement);
    var replacementFinishedWhileTheReleaseWasSending = replacement.isDone();
    var publicNavWhileTheReleaseWasSending =
        fundValues.getValueForDate(TKF100.getIsin(), NAV_DATE).map(FundValue::value);
    sebAccepts.countDown();

    assertThat(release.get(SECONDS_TO_REACH_A_LOCK, SECONDS).state()).isEqualTo(SENT);
    replacement.get(SECONDS_TO_REACH_A_LOCK, SECONDS);
    assertThat(replacementFinishedWhileTheReleaseWasSending).isFalse();
    assertThat(publicNavWhileTheReleaseWasSending)
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo(APPROVED_NAV);
    assertThat(navReportRepository.findPublishedNavPerUnit(NAV_DATE, TKF100.getCode(), "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo(APPROVED_NAV);
    assertThat(calculationsOfTheDate(TKF100)).containsExactly(held, replacementId);
    then(navReportEmailSender)
        .should()
        .send(argThat(rows -> allOf(rows, held)), eq(TKF100), eq(NAV_DATE), any());
  }

  private record Outcome(Future<?> replacement, Future<NavReleaseStatus> release) {}

  private Outcome releaseWhileAReplacementHoldsTheDate(
      UUID replacementId, String navPerUnit, String aum) throws Exception {
    try (Connection tableWriteBarrier = dataSource.getConnection()) {
      holdEveryWriteToNavReport(tableWriteBarrier);
      Future<?> replacement = executor.submit(() -> replace(TUK75, replacementId, navPerUnit, aum));
      awaitEveryRunningTaskWaitingForALock(replacement);

      Future<NavReleaseStatus> release =
          executor.submit(() -> navReleaseService.release(TUK75, NAV_DATE, approval()));
      awaitEveryRunningTaskWaitingForALock(replacement, release);

      tableWriteBarrier.rollback();
      return new Outcome(replacement, release);
    }
  }

  private static void holdEveryWriteToNavReport(Connection connection) throws SQLException {
    connection.setAutoCommit(false);
    try (Statement statement = connection.createStatement()) {
      statement.execute("LOCK TABLE nav_report IN SHARE MODE");
    }
  }

  private void awaitEveryRunningTaskWaitingForALock(Future<?>... tasks)
      throws InterruptedException, TimeoutException {
    long deadline = System.nanoTime() + SECONDS.toNanos(SECONDS_TO_REACH_A_LOCK);
    while (System.nanoTime() - deadline < 0) {
      long running = Stream.of(tasks).filter(task -> !task.isDone()).count();
      if (sessionsWaitingForANavReportLock() >= running) {
        return;
      }
      Thread.sleep(50);
    }
    throw new TimeoutException("Tasks neither waited for a lock nor finished");
  }

  private long sessionsWaitingForANavReportLock() {
    return JdbcClient.create(dataSource)
        .sql(
            """
            SELECT count(*) FROM pg_stat_activity
            WHERE datname = current_database()
              AND pid <> pg_backend_pid()
              AND wait_event_type = 'Lock'
              AND query ILIKE '%nav_report%'
            """)
        .query(Long.class)
        .single();
  }

  private void replace(TulevaFund fund, UUID calculationId, String navPerUnit, String aum) {
    navReportRepository.replaceByNavDateAndFundCode(
        NAV_DATE, fund.getCode(), rows(fund, calculationId, navPerUnit, aum));
  }

  private UUID committedCalculation(TulevaFund fund, String navPerUnit, String aum) {
    var calculationId = UUID.randomUUID();
    navReportRepository.saveAll(rows(fund, calculationId, navPerUnit, aum));
    return calculationId;
  }

  private List<UUID> calculationsOfTheDate(TulevaFund fund) {
    return navReportRepository.findByFundCodeAndNavDateOrderById(fund.getCode(), NAV_DATE).stream()
        .map(NavReportRow::getCalculationId)
        .distinct()
        .toList();
  }

  private static boolean allOf(List<NavReportRow> rows, UUID calculationId) {
    return !rows.isEmpty()
        && rows.stream().allMatch(row -> calculationId.equals(row.getCalculationId()));
  }

  private static NavReleaseStatus sentToSeb(UUID calculationId) {
    return new NavReleaseStatus(
        TUK75.getCode(),
        NAV_DATE,
        calculationId,
        SENT,
        new BigDecimal(APPROVED_NAV),
        new BigDecimal(APPROVED_AUM),
        new BigDecimal(APPROVED_NAV),
        null,
        null,
        null,
        null);
  }

  private static NavReleaseApproval approval() {
    return new NavReleaseApproval(
        new BigDecimal(APPROVED_NAV),
        new BigDecimal(APPROVED_AUM),
        List.of("approver-one", "approver-two"));
  }

  private static List<NavReportRow> rows(
      TulevaFund fund, UUID calculationId, String navPerUnit, String aum) {
    return List.of(
        NavReportRow.builder()
            .navDate(NAV_DATE)
            .fundCode(fund.getCode())
            .accountType("UNITS")
            .accountName("Total outstanding units:")
            .quantity(new BigDecimal("750000000.000"))
            .marketPrice(new BigDecimal(navPerUnit))
            .marketValue(new BigDecimal(aum))
            .calculationId(calculationId)
            .build(),
        NavReportRow.builder()
            .navDate(NAV_DATE)
            .fundCode(fund.getCode())
            .accountType("NAV")
            .accountName("Net Asset Value")
            .quantity(BigDecimal.ONE)
            .marketPrice(new BigDecimal(navPerUnit))
            .marketValue(new BigDecimal(navPerUnit))
            .calculationId(calculationId)
            .build());
  }
}
