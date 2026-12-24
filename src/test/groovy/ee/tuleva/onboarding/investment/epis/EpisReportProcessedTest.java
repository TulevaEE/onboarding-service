package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class EpisReportProcessedTest {

  private static final LocalDate UPLOADED_ON = LocalDate.of(2026, 12, 16);

  @Test
  void pevaRavaReportName_namesR17AndR21() {
    assertThat(new EpisReportProcessed(1L, R17_PEVA, UPLOADED_ON).pevaRavaReportName())
        .isEqualTo("R17");
    assertThat(new EpisReportProcessed(1L, R21_RAVA, UPLOADED_ON).pevaRavaReportName())
        .isEqualTo("R21");
  }

  @Test
  void pevaRavaReportName_refusesAReportThatIsNotPevaOrRava() {
    assertThatThrownBy(
            () ->
                new EpisReportProcessed(1L, R16_FORECASTED_PAYMENTS, UPLOADED_ON)
                    .pevaRavaReportName())
        .isInstanceOf(IllegalStateException.class);
  }
}
