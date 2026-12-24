package ee.tuleva.onboarding.investment.event.trigger;

import static java.time.ZoneOffset.UTC;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.config.SchedulerLockConfiguration;
import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.event.RunKidCalculationRequested;
import ee.tuleva.onboarding.investment.event.RunLimitCheckRequested;
import ee.tuleva.onboarding.investment.jobrun.JobRunRecording;
import ee.tuleva.onboarding.investment.transaction.AdminTokenAuthenticator;
import ee.tuleva.onboarding.investment.transaction.AdminTokenProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import({
  JobRerunController.class,
  JobReruns.class,
  JobRerunLocks.class,
  AdminTokenAuthenticator.class,
  SchedulerLockConfiguration.class,
  JobRunRecording.class,
  JobRerunIT.Jobs.class
})
@TestPropertySource(properties = "scheduling.enabled=true")
@Transactional(propagation = NOT_SUPPORTED)
class JobRerunIT {

  private static final Instant NOW = Instant.parse("2026-12-04T09:00:00Z");
  private static final String OPERATOR_TOKEN = "token-7";
  private static final String OPERATOR = "operator-7";
  private static final StatedOperator STATED_OPERATOR =
      new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1");
  private static final String REASON = "{\"reason\":\"NAV report arrived late\"}";
  private static final ExecutorService RERUNS = Executors.newSingleThreadExecutor();

  @TestConfiguration
  static class Jobs {

    final AtomicInteger limitChecks = new AtomicInteger();
    final AtomicInteger kidCalculations = new AtomicInteger();
    volatile Runnable limitCheck = () -> {};

    @Autowired LockProvider lockProvider;

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }

    @Bean
    AdminTokenProperties adminTokenProperties() {
      return new AdminTokenProperties(
          "shared-token", "ops-token", Map.of(OPERATOR, OPERATOR_TOKEN));
    }

    @Bean
    JobRerunThreads jobRerunThreads() {
      return new JobRerunThreads(RERUNS);
    }

    @EventListener(RunLimitCheckRequested.class)
    void onLimitCheckRequested() {
      limitCheck.run();
      limitChecks.incrementAndGet();
    }

    @EventListener(RunKidCalculationRequested.class)
    void onKidCalculationRequested() {
      SimpleLock ownLock =
          lockProvider
              .lock(
                  new LockConfiguration(
                      NOW, "KidCalculationJob", Duration.ofMinutes(15), Duration.ZERO))
              .orElseThrow(() -> new JobBusyException("KID calculation already running"));
      ownLock.unlock();
      kidCalculations.incrementAndGet();
    }
  }

  @Autowired JobRerunController controller;
  @Autowired Jobs jobs;
  @Autowired LockProvider lockProvider;
  @Autowired JdbcClient jdbcClient;

  MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    jobs.limitCheck = () -> {};
    jobs.limitChecks.set(0);
    jobs.kidCalculations.set(0);
  }

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM investment_job_run").update();
    jdbcClient.sql("DELETE FROM investment_job_trigger").update();
  }

  @AfterAll
  static void deleteTheLocksTheRerunsTook(@Autowired JdbcClient jdbcClient) {
    jdbcClient
        .sql("DELETE FROM shedlock WHERE name IN (:names)")
        .param("names", List.of("LimitCheckJob", "KidCalculationJob", "ReportImportJob"))
        .update();
  }

  @Test
  void aStatedOperatorsRerunRunsTheJobAsAManualRunAndRecordsWhoAndWhy() throws Exception {
    rerun("LimitCheckJob", REASON, asTheStatedOperator())
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.jobName").value("LimitCheckJob"))
        .andExpect(jsonPath("$.status").value("PROCESSING"))
        .andExpect(jsonPath("$.requestedBy").value("operator@tuleva.ee"))
        .andExpect(jsonPath("$.requestedAt").value("2026-12-04T09:00:00Z"));
    waitForTheReruns();

    assertThat(jobs.limitChecks).hasValue(1);
    assertThat(triggers())
        .containsExactly(
            tuple(
                "LimitCheckJob",
                "COMPLETED",
                "NAV report arrived late",
                "operator@tuleva.ee",
                "statement-1"));
    assertThat(runs()).containsExactly(tuple("LimitCheckJob", "MANUAL", "SUCCEEDED", true));
  }

  @Test
  void aTokenHoldersRerunIsRecordedInTheTokenHoldersName() throws Exception {
    rerun("LimitCheckJob", REASON, withTheOperatorsToken()).andExpect(status().isAccepted());
    waitForTheReruns();

    assertThat(triggers())
        .containsExactly(
            tuple("LimitCheckJob", "COMPLETED", "NAV report arrived late", OPERATOR, null));
    assertThat(runs()).containsExactly(tuple("LimitCheckJob", "MANUAL", "SUCCEEDED", true));
  }

  @Test
  void aRerunThatFailsIsRecordedAsAFailedManualRun() throws Exception {
    jobs.limitCheck =
        () -> {
          throw new IllegalStateException("no positions for the day");
        };

    rerun("LimitCheckJob", REASON, asTheStatedOperator()).andExpect(status().isAccepted());
    waitForTheReruns();

    assertThat(triggers())
        .containsExactly(
            tuple(
                "LimitCheckJob",
                "FAILED",
                "NAV report arrived late",
                "operator@tuleva.ee",
                "statement-1"));
    assertThat(runs()).containsExactly(tuple("LimitCheckJob", "MANUAL", "FAILED", true));
  }

  @ParameterizedTest
  @ValueSource(strings = {"TransactionCommandJob", "LimitCheckBackfillJob", "NoSuchJob"})
  void aJobOffTheAllowlistIsNotFoundAndNothingRuns(String jobName) throws Exception {
    rerun(jobName, REASON, asTheStatedOperator()).andExpect(status().isNotFound());
    waitForTheReruns();

    assertThat(triggers()).isEmpty();
    assertThat(runs()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"reason\":null}",
        "{\"reason\":\"\"}",
        "{\"reason\":\"  \"}",
        "{\"reason\":\" a b \"}"
      })
  void aRerunWithoutAReasonOfAtLeastThreeNonBlankCharactersIsABadRequest(String body)
      throws Exception {
    rerun("LimitCheckJob", body, asTheStatedOperator()).andExpect(status().isBadRequest());
    waitForTheReruns();

    assertThat(jobs.limitChecks).hasValue(0);
    assertThat(triggers()).isEmpty();
  }

  @Test
  void aRerunWithNeitherAStatementNorATokenIsUnauthorized() throws Exception {
    rerun("LimitCheckJob", REASON, request -> request).andExpect(status().isUnauthorized());

    assertThat(triggers()).isEmpty();
  }

  @Test
  void aRerunWhileTheSameJobsRerunIsStillRunningIsAConflictAndRunsNothingMore() throws Exception {
    var started = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    jobs.limitCheck =
        () -> {
          started.countDown();
          awaitQuietly(release);
        };

    rerun("LimitCheckJob", REASON, asTheStatedOperator()).andExpect(status().isAccepted());
    assertThat(started.await(10, SECONDS)).isTrue();
    rerun("LimitCheckJob", REASON, withTheOperatorsToken()).andExpect(status().isConflict());
    release.countDown();
    waitForTheReruns();

    assertThat(jobs.limitChecks).hasValue(1);
    assertThat(triggers())
        .containsExactly(
            tuple(
                "LimitCheckJob",
                "COMPLETED",
                "NAV report arrived late",
                "operator@tuleva.ee",
                "statement-1"));
    assertThat(runs()).containsExactly(tuple("LimitCheckJob", "MANUAL", "SUCCEEDED", true));
  }

  @Test
  void aRerunWhileTheScheduledRunHoldsTheJobsLockIsAConflictAndRecordsNothing() throws Exception {
    SimpleLock scheduledRun =
        lockProvider
            .lock(
                new LockConfiguration(
                    NOW, "ReportImportJob", Duration.ofMinutes(55), Duration.ZERO))
            .orElseThrow();
    try {
      rerun("ReportImportJob", REASON, asTheStatedOperator()).andExpect(status().isConflict());
    } finally {
      scheduledRun.unlock();
    }
    waitForTheReruns();

    assertThat(triggers()).isEmpty();
    assertThat(runs()).isEmpty();
  }

  @Test
  void aJobThatTakesItsOwnLockRunsWithTheLockFreeForIt() throws Exception {
    rerun("KidCalculationJob", REASON, asTheStatedOperator()).andExpect(status().isAccepted());
    waitForTheReruns();

    assertThat(jobs.kidCalculations).hasValue(1);
    assertThat(runs()).containsExactly(tuple("KidCalculationJob", "MANUAL", "SUCCEEDED", true));
  }

  @Test
  void aRerunOfAJobThatTakesItsOwnLockWhileThatLockIsHeldIsAConflict() throws Exception {
    SimpleLock running =
        lockProvider
            .lock(
                new LockConfiguration(
                    NOW, "KidCalculationJob", Duration.ofMinutes(15), Duration.ZERO))
            .orElseThrow();
    try {
      rerun("KidCalculationJob", REASON, asTheStatedOperator()).andExpect(status().isConflict());
    } finally {
      running.unlock();
    }
    waitForTheReruns();

    assertThat(jobs.kidCalculations).hasValue(0);
    assertThat(triggers()).isEmpty();
  }

  private interface Caller {
    MockHttpServletRequestBuilder identify(MockHttpServletRequestBuilder request);
  }

  private static Caller asTheStatedOperator() {
    return request -> request.requestAttr(StatedOperator.ATTRIBUTE, STATED_OPERATOR);
  }

  private static Caller withTheOperatorsToken() {
    return request -> request.header("X-Admin-Token", OPERATOR_TOKEN);
  }

  private ResultActions rerun(String jobName, String body, Caller caller) throws Exception {
    return mockMvc.perform(
        caller.identify(
            post("/admin/investment-jobs/{jobName}/runs", jobName)
                .contentType(APPLICATION_JSON)
                .content(body)));
  }

  private void waitForTheReruns() throws Exception {
    RERUNS.submit(() -> {}).get(10, SECONDS);
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(10, SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private List<org.assertj.core.groups.Tuple> triggers() {
    return jdbcClient
        .sql(
            "SELECT job_name, status, reason, requested_by, operator_statement_id"
                + " FROM investment_job_trigger ORDER BY id")
        .query(
            (rs, rowNum) ->
                tuple(
                    rs.getString("job_name"),
                    rs.getString("status"),
                    rs.getString("reason"),
                    rs.getString("requested_by"),
                    rs.getString("operator_statement_id")))
        .list();
  }

  private List<org.assertj.core.groups.Tuple> runs() {
    return jdbcClient
        .sql(
            "SELECT r.job_name, r.trigger_source, r.outcome, t.id IS NOT NULL AS linked"
                + " FROM investment_job_run r"
                + " LEFT JOIN investment_job_trigger t ON t.id = r.job_trigger_id"
                + " ORDER BY r.id")
        .query(
            (rs, rowNum) ->
                tuple(
                    rs.getString("job_name"),
                    rs.getString("trigger_source"),
                    rs.getString("outcome"),
                    rs.getBoolean("linked")))
        .list();
  }
}
