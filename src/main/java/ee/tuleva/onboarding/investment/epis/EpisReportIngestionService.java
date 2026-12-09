package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportProvider.EPIS;

import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.DataDate;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.DataDateInCycle;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.PaymentMonth;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.TiedToCycle;
import ee.tuleva.onboarding.investment.epis.EpisReportUpload.EpisReportUploadBuilder;
import ee.tuleva.onboarding.investment.epis.parser.R16ParsedFlow;
import ee.tuleva.onboarding.investment.epis.parser.R16ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R17ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R21ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R45ReportParser;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.LoadSource;
import ee.tuleva.onboarding.investment.report.ReportLoad;
import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class EpisReportIngestionService {

  private static final int PLAUSIBLE_R16_PAYMENT_MONTHS_FROM_THE_UPLOAD = 12;

  private final InvestmentReportRepository reportRepository;
  private final EpisReportUploadRepository uploadRepository;
  private final EpisReportSummaryRepository summaryRepository;
  private final PevaRavaCycleRepository cycleRepository;
  private final PevaRavaPeriodService periodService;
  private final R45ReportService r45ReportService;
  private final R16ReportParser r16ReportParser;
  private final R17ReportParser r17ReportParser;
  private final R21ReportParser r21ReportParser;
  private final R45ReportParser r45ReportParser;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  @Transactional
  public EpisReportIngestionResult ingestReport(
      ReportType reportType, String csv, String uploadedBy) {
    Received received =
        new Received(reportType, csv, uploadedBy, LocalDate.now(clock), clock.instant());
    return switch (reportType) {
      case R45 -> ingestR45(received);
      case R17_PEVA -> ingestR17(received);
      case R21_RAVA -> ingestR21(received);
      case R16_FORECASTED_PAYMENTS -> ingestR16(received);
      default ->
          throw new IllegalArgumentException(
              "Unsupported EPIS report type: reportType=" + reportType);
    };
  }

  private EpisReportIngestionResult ingestR45(Received received) {
    LocalDate tehtud = r45ReportParser.tehtudDateOn(received.csv(), received.today());
    EpisReportUpload upload = keep(received, tehtud, UnaryOperator.identity());
    r45ReportService.processAndStore(upload);
    return ingested(received, upload, new DataDate(tehtud));
  }

  private EpisReportIngestionResult ingestR17(Received received) {
    PevaRavaPeriod period = activePeriod(received.today());
    PevaRavaCycle cycle = period.cycle();
    Map<String, R17Result> parsed =
        r17ReportParser.parse(received.csv(), cycle.lockDate(), cycle.execDate());
    LocalDate seisuga = seisugaOf(received);
    PevaRavaCycleEntity cycleEntity = savedCycle(period);

    EpisReportUpload upload =
        keep(received, seisuga, uploaded -> uploaded.pevaRavaCycleId(cycleEntity.getId()));
    storeSummaries(
        upload,
        received.today(),
        parsed,
        (data, result) -> {
          data.put("pikUnits", result.pikUnits());
          data.put("switchingNetUnits", result.switchingNetUnits());
        });
    return ingested(received, upload, new DataDateInCycle(seisuga, cycle));
  }

  private LocalDate seisugaOf(Received received) {
    LocalDate seisuga = r17ReportParser.seisugaDate(received.csv());
    if (seisuga == null) {
      throw new IllegalStateException(
          "R17 parsed without a Seisuga date: uploadedAt=" + received.uploadedAt());
    }
    return seisuga;
  }

  private EpisReportIngestionResult ingestR21(Received received) {
    PevaRavaPeriod period = activePeriod(received.today());
    Map<String, R21Result> parsed =
        r21ReportParser.parse(received.csv(), YearMonth.from(period.cycle().execDate()));
    PevaRavaCycleEntity cycleEntity = savedCycle(period);

    EpisReportUpload upload =
        keep(received, null, uploaded -> uploaded.pevaRavaCycleId(cycleEntity.getId()));
    storeSummaries(
        upload,
        received.today(),
        parsed,
        (data, result) -> data.put("ravaUnits", result.ravaUnits()));
    return ingested(received, upload, new TiedToCycle(period.cycle()));
  }

  private EpisReportIngestionResult ingestR16(Received received) {
    Map<String, R16ParsedFlow> parsed = r16ReportParser.parse(received.csv());
    if (parsed.isEmpty()) {
      throw new IllegalArgumentException("R16 report contains no recognized fund rows");
    }
    YearMonth paymentMonth = parsed.values().iterator().next().paymentMonth();
    requirePlausible(paymentMonth, received.today());

    EpisReportUpload upload =
        keep(received, null, uploaded -> uploaded.paymentMonthStart(paymentMonth.atDay(1)));
    storeSummaries(
        upload,
        paymentMonth.atDay(1),
        parsed,
        (data, flow) -> {
          data.put("fondimaksedUnits", flow.fondimaksedUnits());
          data.put("uhekordsedUnits", flow.uhekordsedUnits());
          data.put("paymentMonth", flow.paymentMonth().toString());
        });
    return ingested(received, upload, new PaymentMonth(paymentMonth));
  }

  private static void requirePlausible(YearMonth paymentMonth, LocalDate today) {
    YearMonth uploadMonth = YearMonth.from(today);
    if (paymentMonth.isBefore(uploadMonth.minusMonths(PLAUSIBLE_R16_PAYMENT_MONTHS_FROM_THE_UPLOAD))
        || paymentMonth.isAfter(
            uploadMonth.plusMonths(PLAUSIBLE_R16_PAYMENT_MONTHS_FROM_THE_UPLOAD))) {
      throw new IllegalArgumentException(
          "R16 Kuu implausibly far from the upload month: paymentMonth="
              + paymentMonth
              + ", uploadMonth="
              + uploadMonth);
    }
  }

  private EpisReportUpload keep(
      Received received,
      @Nullable LocalDate dataDate,
      UnaryOperator<EpisReportUploadBuilder> period) {
    InvestmentReport day = recordDayLoad(received, dataDate);
    return uploadRepository.save(
        period
            .apply(
                EpisReportUpload.builder()
                    .reportType(received.reportType())
                    .content(received.csv())
                    .dataDate(dataDate)
                    .uploadedBy(received.uploadedBy())
                    .uploadedAt(received.uploadedAt())
                    .investmentReportId(day.getId()))
            .build());
  }

  private InvestmentReport recordDayLoad(Received received, @Nullable LocalDate dataDate) {
    InvestmentReport report =
        reportRepository
            .findByProviderAndReportTypeAndReportDate(EPIS, received.reportType(), received.today())
            .orElseGet(
                () ->
                    InvestmentReport.builder()
                        .provider(EPIS)
                        .reportType(received.reportType())
                        .reportDate(received.today())
                        .createdAt(received.uploadedAt())
                        .build());
    report.setRawData(List.of());
    report.recordLoad(
        new ReportLoad(LoadSource.upload(received.uploadedBy()), received.uploadedAt(), dataDate));
    return reportRepository.save(report);
  }

  private <T> void storeSummaries(
      EpisReportUpload upload,
      LocalDate summaryDate,
      Map<String, T> resultsByFundCode,
      BiConsumer<Map<String, Object>, T> dataWriter) {
    summaryRepository.saveAll(
        resultsByFundCode.entrySet().stream()
            .map(
                entry -> {
                  TulevaFund fund = TulevaFund.fromCode(entry.getKey());
                  Map<String, Object> data = new LinkedHashMap<>();
                  dataWriter.accept(data, entry.getValue());
                  return EpisReportSummary.builder()
                      .uploadId(upload.getId())
                      .reportType(upload.getReportType())
                      .reportDate(summaryDate)
                      .fund(fund)
                      .fundIsin(fund.getIsin())
                      .data(data)
                      .build();
                })
            .toList());
  }

  private PevaRavaCycleEntity savedCycle(PevaRavaPeriod period) {
    PevaRavaCycle cycle = period.cycle();
    PevaRavaCycleEntity entity =
        cycleRepository
            .findByExecDate(cycle.execDate())
            .orElseGet(() -> PevaRavaCycleEntity.forCycle(cycle));
    entity.setPhase(period.phase());
    return cycleRepository.save(entity);
  }

  private PevaRavaPeriod activePeriod(LocalDate today) {
    return periodService
        .getCurrentPeriod(today)
        .orElseThrow(
            () ->
                new EpisReportRefusedException("No active PEVA/RAVA cycle found: today=" + today));
  }

  private EpisReportIngestionResult ingested(
      Received received, EpisReportUpload upload, EpisReportPeriod period) {
    Long reportId = upload.getInvestmentReportId();
    Map<TulevaFund, Map<String, Object>> fundSummaries = storedSummaries(upload.getId());
    eventPublisher.publishEvent(
        new EpisReportProcessed(reportId, received.reportType(), received.today()));
    log.info(
        "EPIS report ingested: reportId={}, uploadId={}, reportType={}, reportDate={}, period={},"
            + " funds={}",
        reportId,
        upload.getId(),
        received.reportType(),
        received.today(),
        period,
        fundSummaries.keySet());
    return new EpisReportIngestionResult(
        reportId, upload.getId(), received.reportType(), received.today(), period, fundSummaries);
  }

  private Map<TulevaFund, Map<String, Object>> storedSummaries(Long uploadId) {
    Map<TulevaFund, Map<String, Object>> summaries = new LinkedHashMap<>();
    summaryRepository
        .findByUploadId(uploadId)
        .forEach(summary -> summaries.put(summary.getFund(), summary.getData()));
    return summaries;
  }

  private record Received(
      ReportType reportType, String csv, String uploadedBy, LocalDate today, Instant uploadedAt) {}
}
