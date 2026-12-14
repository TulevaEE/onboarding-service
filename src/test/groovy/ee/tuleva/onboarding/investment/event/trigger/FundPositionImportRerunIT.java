package ee.tuleva.onboarding.investment.event.trigger;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.time.ZoneOffset.UTC;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.then;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.investment.check.health.HealthCheckNotifier;
import ee.tuleva.onboarding.investment.check.health.HealthCheckService;
import ee.tuleva.onboarding.investment.jobrun.JobRunRecorder;
import ee.tuleva.onboarding.investment.jobrun.JobRunRecording;
import ee.tuleva.onboarding.investment.position.FundPositionImportJob;
import ee.tuleva.onboarding.investment.position.FundPositionImportRerun;
import ee.tuleva.onboarding.investment.position.FundPositionImportService;
import ee.tuleva.onboarding.investment.position.FundPositionLedgerService;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.position.parser.SebFundPositionParser;
import ee.tuleva.onboarding.investment.report.CsvToJsonConverter;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.report.SebReportAsOfDate;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineNotifier;
import ee.tuleva.onboarding.pipeline.PipelineRunner;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.time.ClockHolder;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import({
  FundPositionImportJob.class,
  FundPositionImportRerun.class,
  FundPositionImportService.class,
  SebFundPositionParser.class,
  SebReportAsOfDate.class,
  InvestmentReportService.class,
  CsvToJsonConverter.class,
  PipelineTracker.class,
  PipelineNotifier.class,
  PipelineRunner.class,
  JobRunRecording.class,
  FundPositionImportRerunIT.FixedClock.class
})
@Transactional(propagation = NOT_SUPPORTED)
class FundPositionImportRerunIT {

  private static final Instant NOW = Instant.parse("2026-12-04T09:00:00Z");
  private static final LocalDate YESTERDAY = LocalDate.parse("2026-12-03");
  private static final String RERUN = "FundPositionImportJob";

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @MockitoBean HealthCheckService healthCheckService;
  @MockitoBean HealthCheckNotifier healthCheckNotifier;
  @MockitoBean FundPositionLedgerService fundPositionLedgerService;
  @MockitoBean OperationsNotificationService notificationService;

  @Autowired JobTriggerRepository triggerRepository;
  @Autowired InvestmentReportRepository reportRepository;
  @Autowired FundPositionRepository positionRepository;
  @Autowired ApplicationEventPublisher eventPublisher;
  @Autowired JobRunRecorder jobRunRecorder;
  @Autowired JdbcClient jdbcClient;

  @BeforeEach
  void fixTheClock() {
    ClockHolder.setClock(Clock.fixed(NOW, UTC));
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
  void aRerunWhosePositionImportCrashesFailsItsTriggerAndPostsTheImportFailure() {
    reportRepository.save(positionsReportWithACurrencyTheTableCannotHold(YESTERDAY));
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

            ❌ Position Import FAILED (0s)
                 Position import crashed, cause in the application log: provider=SEB, dates=[2026-12-03], error=DataIntegrityViolationException
            ✅ Health Check (0s)
            ⏭️ Execution Matching (skipped)
            ⏭️ Fee Accrual Sync (skipped)
            ⏭️ Instrument Fee Accrual (skipped)

            Fix and re-trigger:
            INSERT INTO investment_job_trigger (job_name) VALUES ('FundPositionImportJob');""",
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

  private static InvestmentReport positionsReportWithACurrencyTheTableCannotHold(LocalDate date) {
    return InvestmentReport.builder()
        .provider(SEB)
        .reportType(POSITIONS)
        .reportDate(date)
        .rawData(
            List.of(
                Map.ofEntries(
                    entry("Client name", "TUK75"),
                    entry("Account", "Custody"),
                    entry("ISIN", "IE00BFG1TM61"),
                    entry("Name", "ISHARES DEV WLD ESG"),
                    entry("Quantity", "1000"),
                    entry("Currency", "EURO"),
                    entry("Market Value (EUR)", "33500"))))
        .metadata(Map.of("asOfDate", date.toString(), "sentDate", date.plusDays(1).toString()))
        .createdAt(NOW)
        .build();
  }
}
