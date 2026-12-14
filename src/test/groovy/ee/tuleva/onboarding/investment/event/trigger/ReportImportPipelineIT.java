package ee.tuleva.onboarding.investment.event.trigger;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.pipeline.PipelineStep.FEE_ACCRUAL_SYNC;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.then;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.investment.check.health.HealthCheckNotifier;
import ee.tuleva.onboarding.investment.check.health.HealthCheckService;
import ee.tuleva.onboarding.investment.event.FundPositionsImported;
import ee.tuleva.onboarding.investment.jobrun.JobRunRecorder;
import ee.tuleva.onboarding.investment.jobrun.JobRunRecording;
import ee.tuleva.onboarding.investment.position.FundPositionImportJob;
import ee.tuleva.onboarding.investment.position.FundPositionImportService;
import ee.tuleva.onboarding.investment.position.FundPositionLedgerService;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.position.parser.SebFundPositionParser;
import ee.tuleva.onboarding.investment.report.CsvToJsonConverter;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.report.ReportImportJob;
import ee.tuleva.onboarding.investment.report.ReportProvider;
import ee.tuleva.onboarding.investment.report.ReportSource;
import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.investment.report.SebReportAsOfDate;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineNotifier;
import ee.tuleva.onboarding.pipeline.PipelineRunner;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.time.ClockHolder;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import({
  ReportImportJob.class,
  FundPositionImportJob.class,
  FundPositionImportService.class,
  SebFundPositionParser.class,
  SebReportAsOfDate.class,
  InvestmentReportService.class,
  CsvToJsonConverter.class,
  PipelineTracker.class,
  PipelineNotifier.class,
  PipelineRunner.class,
  JobRunRecording.class,
  ReportImportPipelineIT.TestSetup.class
})
@Transactional(propagation = NOT_SUPPORTED)
class ReportImportPipelineIT {

  private static final Instant NOW = Instant.parse("2026-12-04T09:00:00Z");
  private static final LocalDate YESTERDAY = LocalDate.parse("2026-12-03");
  private static final String RERUN = "ReportImportJob";
  private static final String HEADER =
      "Client name;Account;ISIN;Name;Quantity;Currency;Market Value (EUR)\n";
  private static final String IMPORTABLE_ROW =
      "TUK75;Custody;IE00BFG1TM61;ISHARES DEV WLD ESG;1000;EUR;33500\n";
  private static final String ROW_WITH_A_CURRENCY_THE_TABLE_CANNOT_HOLD =
      "TUK75;Custody;IE00BFG1TM61;ISHARES DEV WLD ESG;1000;EURO;33500\n";

  @TestConfiguration
  static class TestSetup {

    volatile String positionsFile = HEADER + IMPORTABLE_ROW;
    volatile Runnable bucketRead = () -> {};
    volatile Runnable feeAccrualSync = () -> {};

    @Autowired PipelineTracker pipelineTracker;

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }

    @Bean
    ReportSource sebBucket() {
      return new ReportSource() {
        @Override
        public ReportProvider getProvider() {
          return SEB;
        }

        @Override
        public List<ReportType> getSupportedReportTypes() {
          return List.of(POSITIONS);
        }

        @Override
        public Optional<InputStream> fetch(ReportType reportType, LocalDate date) {
          bucketRead.run();
          return date.equals(YESTERDAY)
              ? Optional.of(new ByteArrayInputStream(positionsFile.getBytes(UTF_8)))
              : Optional.empty();
        }

        @Override
        public Optional<Instant> getLastModified(ReportType reportType, LocalDate date) {
          return Optional.empty();
        }

        @Override
        public String getBucket() {
          return "test-bucket";
        }

        @Override
        public String getKey(ReportType reportType, LocalDate date) {
          return "seb/" + date + "_positions.csv";
        }
      };
    }

    @EventListener(FundPositionsImported.class)
    void onFundPositionsImported() {
      pipelineTracker.stepStarted(FEE_ACCRUAL_SYNC);
      feeAccrualSync.run();
      pipelineTracker.stepCompleted(FEE_ACCRUAL_SYNC);
    }
  }

  @MockitoBean HealthCheckService healthCheckService;
  @MockitoBean HealthCheckNotifier healthCheckNotifier;
  @MockitoBean FundPositionLedgerService fundPositionLedgerService;
  @MockitoBean OperationsNotificationService notificationService;

  @Autowired TestSetup testSetup;
  @Autowired ReportImportJob reportImportJob;
  @Autowired JobTriggerRepository triggerRepository;
  @Autowired InvestmentReportRepository reportRepository;
  @Autowired FundPositionRepository positionRepository;
  @Autowired ApplicationEventPublisher eventPublisher;
  @Autowired JobRunRecorder jobRunRecorder;
  @Autowired JdbcClient jdbcClient;

  @BeforeEach
  void fixTheClock() {
    ClockHolder.setClock(Clock.fixed(NOW, UTC));
    testSetup.positionsFile = HEADER + IMPORTABLE_ROW;
    testSetup.bucketRead = () -> {};
    testSetup.feeAccrualSync = () -> {};
  }

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM investment_job_run").update();
    triggerRepository.deleteAll();
    positionRepository.deleteAll();
    reportRepository.deleteAll();
    ClockHolder.setDefaultClock();
  }

  @Test
  void aReportImportRerunWhoseChainedPositionImportCrashesFailsItsTriggerAndPostsTheFailure() {
    testSetup.positionsFile = HEADER + ROW_WITH_A_CURRENCY_THE_TABLE_CANNOT_HOLD;
    triggerRepository.save(JobTrigger.builder().jobName(RERUN).build());

    poller().poll();

    assertThat(triggerRepository.findAll())
        .extracting(JobTrigger::getJobName, JobTrigger::getStatus)
        .containsExactly(tuple(RERUN, "FAILED"));
    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ Import PIPELINE [manual] FAILED

            ✅ Report Import (0s)
            ❌ Position Import FAILED (0s)
                 Position import crashed, cause in the application log: provider=SEB, dates=[2026-12-03], error=DataIntegrityViolationException
            ✅ Health Check (0s)
            ✅ Fee Accrual Sync (0s)
            ⏭️ Execution Matching (skipped)
            ⏭️ Instrument Fee Accrual (skipped)

            Fix and re-trigger:
            INSERT INTO investment_job_trigger (job_name) VALUES ('FundPositionImportJob');""",
            INVESTMENT);
  }

  @Test
  void aReportImportRerunWhoseReportFailsToImportFailsItsTrigger() {
    testSetup.bucketRead =
        () -> {
          throw new IllegalStateException("S3 unreachable");
        };
    triggerRepository.save(JobTrigger.builder().jobName(RERUN).build());

    poller().poll();

    assertThat(triggerRepository.findAll())
        .extracting(JobTrigger::getJobName, JobTrigger::getStatus)
        .containsExactly(tuple(RERUN, "FAILED"));
  }

  @Test
  void aScheduledReportImportWhoseChainThrowsPostsTheStepItLeftRunningAsFailed() {
    testSetup.feeAccrualSync =
        () -> {
          throw new IllegalStateException("Fee accrual position sync failed for 1 fund(s)");
        };

    reportImportJob.schedule();

    then(notificationService)
        .should()
        .sendMessage(
            """
            ❌ Import PIPELINE FAILED

            ✅ Report Import (0s)
            ✅ Position Import (0s)
            ✅ Health Check (0s)
            ❌ Fee Accrual Sync FAILED (0s)
                 Fee accrual position sync failed for 1 fund(s)
            ⏭️ Execution Matching (skipped)
            ⏭️ Instrument Fee Accrual (skipped)

            Chain stopped. Fix and re-trigger:
            INSERT INTO investment_job_trigger (job_name) VALUES ('FeeAccrualPositionSyncJob');""",
            INVESTMENT);
  }

  private JobTriggerPoller poller() {
    return new JobTriggerPoller(
        triggerRepository,
        eventPublisher,
        notificationService,
        new JobTriggerLease(),
        jobRunRecorder);
  }
}
