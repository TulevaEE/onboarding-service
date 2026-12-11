package ee.tuleva.onboarding.investment.epis;

import static jakarta.persistence.EnumType.STRING;
import static jakarta.persistence.GenerationType.IDENTITY;
import static lombok.AccessLevel.PACKAGE;
import static lombok.AccessLevel.PRIVATE;
import static lombok.AccessLevel.PROTECTED;

import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "epis_report_upload")
@Builder(access = PACKAGE)
@NoArgsConstructor(access = PROTECTED)
@AllArgsConstructor(access = PRIVATE)
public class EpisReportUpload {

  @Getter
  @Id
  @GeneratedValue(strategy = IDENTITY)
  private Long id;

  @Getter
  @NotNull
  @Enumerated(STRING)
  private ReportType reportType;

  @NotNull private String content;

  private @Nullable LocalDate dataDate;

  @Column(name = "payment_month")
  private @Nullable LocalDate paymentMonthStart;

  private @Nullable Long pevaRavaCycleId;

  @NotNull private String uploadedBy;

  @NotNull private Instant uploadedAt;

  @Getter @NotNull private Long investmentReportId;

  String contentOf(ReportType expected) {
    if (reportType != expected) {
      throw new IllegalArgumentException(
          "Upload is not of the expected report type: uploadId="
              + id
              + ", reportType="
              + reportType
              + ", expected="
              + expected);
    }
    return content;
  }

  LocalDate requiredDataDate() {
    if (dataDate == null) {
      throw new IllegalStateException(
          "Upload without a data date: uploadId=" + id + ", reportType=" + reportType);
    }
    return dataDate;
  }

  YearMonth requiredPaymentMonth() {
    if (paymentMonthStart == null) {
      throw new IllegalStateException(
          "Upload without a payment month: uploadId=" + id + ", reportType=" + reportType);
    }
    return YearMonth.from(paymentMonthStart);
  }

  EpisReportIngestionResult ingested(
      LocalDate reportDate,
      EpisReportPeriod period,
      Map<TulevaFund, Map<String, Object>> fundSummaries) {
    return new EpisReportIngestionResult(
        investmentReportId, id, reportType, reportDate, period, fundSummaries);
  }
}
