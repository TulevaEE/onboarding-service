package ee.tuleva.onboarding.investment.epis;

import static jakarta.persistence.EnumType.STRING;
import static jakarta.persistence.GenerationType.IDENTITY;
import static lombok.AccessLevel.PACKAGE;
import static lombok.AccessLevel.PRIVATE;
import static lombok.AccessLevel.PROTECTED;

import ee.tuleva.onboarding.investment.report.ReportType;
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
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "epis_report_upload")
@Getter
@Builder(access = PACKAGE)
@NoArgsConstructor(access = PROTECTED)
@AllArgsConstructor(access = PRIVATE)
public class EpisReportUpload {

  @Id
  @GeneratedValue(strategy = IDENTITY)
  private Long id;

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

  @NotNull private Long investmentReportId;

  public @Nullable YearMonth getPaymentMonth() {
    return paymentMonthStart == null ? null : YearMonth.from(paymentMonthStart);
  }

  LocalDate requiredDataDate() {
    if (dataDate == null) {
      throw new IllegalStateException(
          "Upload without a data date: uploadId=" + id + ", reportType=" + reportType);
    }
    return dataDate;
  }
}
