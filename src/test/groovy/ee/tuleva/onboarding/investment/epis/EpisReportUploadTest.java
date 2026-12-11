package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

class EpisReportUploadTest {

  @Test
  void anR16UploadNamesTheMonthItsPaymentsFallIn() {
    EpisReportUpload upload =
        EpisReportUpload.builder()
            .reportType(R16_FORECASTED_PAYMENTS)
            .paymentMonthStart(LocalDate.of(2026, 8, 1))
            .build();

    assertThat(upload.requiredPaymentMonth()).isEqualTo(YearMonth.of(2026, 8));
  }

  @Test
  void anUploadWithoutAPaymentMonthRefusesToNameOne() {
    EpisReportUpload upload =
        EpisReportUpload.builder().reportType(R16_FORECASTED_PAYMENTS).build();

    assertThatThrownBy(upload::requiredPaymentMonth).isInstanceOf(IllegalStateException.class);
  }
}
