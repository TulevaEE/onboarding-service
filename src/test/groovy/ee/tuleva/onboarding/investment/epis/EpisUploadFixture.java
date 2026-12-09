package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportProvider.EPIS;
import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.ReportType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;

public class EpisUploadFixture {

  private static final String UPLOADER = "operator-a";

  private final InvestmentReportRepository reportRepository;
  private final EpisReportUploadRepository uploadRepository;

  public EpisUploadFixture(
      InvestmentReportRepository reportRepository, EpisReportUploadRepository uploadRepository) {
    this.reportRepository = reportRepository;
    this.uploadRepository = uploadRepository;
  }

  public EpisReportUpload r45(LocalDate dataDate, String csv) {
    return uploadRepository.save(upload(R45, dataDate, csv).dataDate(dataDate).build());
  }

  public EpisReportUpload r16(YearMonth paymentMonth, LocalDate uploadDay) {
    return uploadRepository.save(
        upload(R16_FORECASTED_PAYMENTS, uploadDay, "R16")
            .paymentMonthStart(paymentMonth.atDay(1))
            .build());
  }

  public EpisReportUpload forCycle(ReportType reportType, Long cycleId, LocalDate uploadDay) {
    return uploadRepository.save(
        upload(reportType, uploadDay, reportType.name()).pevaRavaCycleId(cycleId).build());
  }

  private EpisReportUpload.EpisReportUploadBuilder upload(
      ReportType reportType, LocalDate uploadDay, String content) {
    Instant uploadedAt = Instant.now();
    InvestmentReport day =
        reportRepository
            .findByProviderAndReportTypeAndReportDate(EPIS, reportType, uploadDay)
            .orElseGet(
                () ->
                    reportRepository.save(
                        InvestmentReport.builder()
                            .provider(EPIS)
                            .reportType(reportType)
                            .reportDate(uploadDay)
                            .createdAt(uploadedAt)
                            .build()));
    return EpisReportUpload.builder()
        .reportType(reportType)
        .content(content)
        .uploadedBy(UPLOADER)
        .uploadedAt(uploadedAt)
        .investmentReportId(day.getId());
  }
}
