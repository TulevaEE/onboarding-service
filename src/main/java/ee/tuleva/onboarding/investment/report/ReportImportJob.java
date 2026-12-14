package ee.tuleva.onboarding.investment.report;

import static ee.tuleva.onboarding.investment.JobRunSchedule.*;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.pipeline.PipelineStep.REPORT_IMPORT;
import static java.util.Objects.requireNonNullElse;

import ee.tuleva.onboarding.investment.event.ReportImportCompleted;
import ee.tuleva.onboarding.investment.event.RunReportImportRequested;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineRunner;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReportImportJob {

  static final int LOOKBACK_DAYS = 7;
  private static final String CSV_FINGERPRINT = "csvSha256";
  private static final String JOB_NAME = ReportImportJob.class.getSimpleName();
  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private final List<ReportSource> sources;
  private final InvestmentReportService reportService;
  private final Clock clock;
  private final ApplicationEventPublisher eventPublisher;
  private final PipelineTracker pipelineTracker;
  private final PipelineRunner pipelineRunner;
  private final OperationsNotificationService notificationService;

  @Scheduled(cron = IMPORT_BUSINESS_HOURS, zone = TIMEZONE)
  @SchedulerLock(name = "ReportImportJob", lockAtMostFor = "55m", lockAtLeastFor = "4m")
  public void schedule() {
    var trigger =
        "cron:"
            + LocalTime.now(clock.withZone(ESTONIAN_ZONE))
                .truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
    pipelineRunner.runScheduledImport(trigger, this::importReports);
  }

  @EventListener(RunReportImportRequested.class)
  public void onReportImportRequested() {
    pipelineRunner.rerunImport(JOB_NAME, this::importReports);
  }

  private void importReports() {
    pipelineTracker.stepStarted(REPORT_IMPORT);
    runImport().reportTo(pipelineTracker);
  }

  ReportImportRun runImport() {
    var run = new ReportImportRun();
    LocalDate today = LocalDate.now(clock);
    IntStream.rangeClosed(1, LOOKBACK_DAYS)
        .mapToObj(today::minusDays)
        .forEach(
            date -> {
              try {
                importForDate(date, run);
              } catch (Exception e) {
                log.error("Report import failed, continuing with next date: date={}", date, e);
                run.failed("date=" + date);
              }
            });
    return run;
  }

  public void importForDate(LocalDate date) {
    importForDate(date, new ReportImportRun());
  }

  private void importForDate(LocalDate date, ReportImportRun run) {
    log.info("Starting report import: date={}", date);

    for (ReportSource source : sources) {
      for (ReportType reportType : source.getSupportedReportTypes()) {
        importReportWithoutStoppingTheOthers(source, reportType, date, run);
      }
    }
  }

  private void importReportWithoutStoppingTheOthers(
      ReportSource source, ReportType reportType, LocalDate date, ReportImportRun run) {
    try {
      importReport(source, reportType, date);
    } catch (RuntimeException e) {
      log.error(
          "Report import failed, continuing with the next report: provider={}, reportType={},"
              + " date={}",
          source.getProvider(),
          reportType,
          date,
          e);
      if (!pipelineTracker.runningStepsAfterFailed(
          REPORT_IMPORT, requireNonNullElse(e.getMessage(), e.toString()))) {
        run.failed(
            "provider=%s, reportType=%s, date=%s"
                .formatted(source.getProvider(), reportType, date));
      }
    }
  }

  public void importForProviderAndDate(ReportProvider provider, LocalDate date) {
    log.info("Starting report import: provider={}, date={}", provider, date);

    sources.stream()
        .filter(source -> source.getProvider() == provider)
        .forEach(
            source -> {
              for (ReportType reportType : source.getSupportedReportTypes()) {
                importReport(source, reportType, date);
              }
            });
  }

  public void forceImportForProviderAndDate(ReportProvider provider, LocalDate date) {
    log.info("Force re-importing report: provider={}, date={}", provider, date);

    sources.stream()
        .filter(source -> source.getProvider() == provider)
        .forEach(
            source -> {
              for (ReportType reportType : source.getSupportedReportTypes()) {
                forceImportReport(source, reportType, date);
              }
            });
  }

  private void forceImportReport(ReportSource source, ReportType reportType, LocalDate date) {
    Optional<InputStream> stream = source.fetch(reportType, date);
    if (stream.isEmpty()) {
      return;
    }
    saveReport(source, reportType, date, readCsv(source, reportType, date, stream.get()));
  }

  private void importReport(ReportSource source, ReportType reportType, LocalDate date) {
    ReportProvider provider = source.getProvider();

    Optional<InvestmentReport> existing = reportService.getReport(provider, reportType, date);
    if (existing.isPresent() && !shouldRefresh(source, reportType, date, existing.get())) {
      log.info(
          "Report up to date: provider={}, reportType={}, date={}", provider, reportType, date);
      return;
    }

    Optional<InputStream> stream = source.fetch(reportType, date);
    if (stream.isEmpty()) {
      return;
    }

    byte[] csvBytes = readCsv(source, reportType, date, stream.get());
    existing.ifPresent(
        stored ->
            notifyResend(
                source,
                reportType,
                date,
                comparedWithStored(
                    stored.getMetadata().get(CSV_FINGERPRINT), fingerprintOf(csvBytes))));
    saveReport(source, reportType, date, csvBytes);
  }

  private void notifyResend(
      ReportSource source, ReportType reportType, LocalDate date, String comparison) {
    try {
      notificationService.sendMessage(
          "%s re-sent %s: %s"
              .formatted(source.getProvider(), source.getKey(reportType, date), comparison),
          INVESTMENT);
    } catch (RuntimeException e) {
      log.error(
          "Report resend notice failed: provider={}, reportType={}, date={}",
          source.getProvider(),
          reportType,
          date,
          e);
    }
  }

  private static String comparedWithStored(@Nullable Object storedFingerprint, String fingerprint) {
    if (storedFingerprint == null) {
      return "the stored file has no fingerprint to compare with";
    }
    return storedFingerprint.equals(fingerprint)
        ? "identical to the stored file"
        : "it differs from the stored file";
  }

  private static String fingerprintOf(byte[] csvBytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(csvBytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  private byte[] readCsv(
      ReportSource source, ReportType reportType, LocalDate date, InputStream csvStream) {
    try (csvStream) {
      return csvStream.readAllBytes();
    } catch (IOException e) {
      log.error(
          "Report import failed: provider={}, reportType={}, date={}",
          source.getProvider(),
          reportType,
          date,
          e);
      throw new RuntimeException(
          "Report import failed: provider="
              + source.getProvider()
              + ", reportType="
              + reportType
              + ", date="
              + date,
          e);
    }
  }

  private void saveReport(
      ReportSource source, ReportType reportType, LocalDate date, byte[] csvBytes) {
    ReportProvider provider = source.getProvider();
    Map<String, Object> metadata = new HashMap<>();
    metadata.put(CSV_FINGERPRINT, fingerprintOf(csvBytes));
    metadata.put("s3Bucket", source.getBucket());
    metadata.put("s3Key", source.getKey(reportType, date));
    metadata.put("importTimestamp", clock.instant().toString());
    source
        .getLastModified(reportType, date)
        .ifPresent(instant -> metadata.put("s3LastModified", instant.toString()));
    metadata.putAll(source.extractCsvMetadata(csvBytes));
    metadata.putAll(
        new ReportLoad(LoadSource.job(JOB_NAME), clock.instant(), dataDate(metadata, date))
            .asMetadata());

    InvestmentReport report =
        reportService.saveReport(
            provider,
            reportType,
            date,
            new ByteArrayInputStream(csvBytes),
            source.getCsvDelimiter(),
            source.getHeaderRowIndex(),
            metadata);

    int rowCount = report.getRawData().size();
    log.info(
        "Report import completed: provider={}, reportType={}, date={}, rowCount={}",
        provider,
        reportType,
        date,
        rowCount);

    eventPublisher.publishEvent(new ReportImportCompleted(provider, reportType, date, rowCount));
  }

  private static LocalDate dataDate(Map<String, Object> metadata, LocalDate reportDate) {
    return Optional.ofNullable(SebReportHeaders.asOfDate(metadata, List.of())).orElse(reportDate);
  }

  private boolean shouldRefresh(
      ReportSource source, ReportType reportType, LocalDate date, InvestmentReport existing) {
    if (date.isBefore(LocalDate.now(clock).minusDays(LOOKBACK_DAYS))) {
      return false;
    }
    Optional<Instant> s3LastModified = source.getLastModified(reportType, date);
    if (s3LastModified.isEmpty()) {
      return false;
    }
    Object stored = existing.getMetadata().get("s3LastModified");
    return stored == null || !s3LastModified.get().toString().equals(stored.toString());
  }
}
