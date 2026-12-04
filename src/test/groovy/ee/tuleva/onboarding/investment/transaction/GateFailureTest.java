package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_PEVA_RAVA_REPORTS;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_POSITION_REPORT;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_R16;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_R45;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.NO_R45_LOADED;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.STALE_POSITION_REPORT;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPevaRavaReports;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR16;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR45;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.StalePositionReport;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GateFailureTest {

  @Test
  void aStalePositionReportIsKindedWithTheReportFoundAndTheOneNeeded_keepingItsSlackText() {
    var failure = new StalePositionReport(LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 17));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                STALE_POSITION_REPORT,
                failure.slackLine(),
                Map.of(
                    "reportTypes", List.of("POSITIONS"),
                    "latestReportDate", "2026-11-13",
                    "requiredReportDate", "2026-11-17")));
  }

  @Test
  void aMissingPositionReportIsKindedWithTheReportNeeded() {
    var failure = new MissingPositionReport(LocalDate.of(2026, 11, 17));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MISSING_POSITION_REPORT,
                failure.slackLine(),
                Map.of("reportTypes", List.of("POSITIONS"), "requiredReportDate", "2026-11-17")));
  }

  @Test
  void aMissingR45IsKindedWithTheDayNeededAndTheLatestLoaded() {
    var failure = new MissingR45(LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 17));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MISSING_R45,
                failure.slackLine(),
                Map.of(
                    "reportTypes", List.of("R45"),
                    "reportDate", "2026-11-18",
                    "latestReportDate", "2026-11-17")));
  }

  @Test
  void anR45NeverLoadedIsKindedApartFromAnOutdatedOne() {
    var failure = new NoR45Loaded(LocalDate.of(2026, 11, 18));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                NO_R45_LOADED,
                failure.slackLine(),
                Map.of("reportTypes", List.of("R45"), "reportDate", "2026-11-18")));
  }

  @Test
  void missingPevaRavaReportsNameOnlyTheReportsMissing() {
    var failure =
        new MissingPevaRavaReports(
            List.of(R21_RAVA), LocalDate.of(2027, 1, 4), LocalDate.of(2026, 12, 14));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MISSING_PEVA_RAVA_REPORTS,
                failure.slackLine(),
                Map.of(
                    "reportTypes", List.of("R21_RAVA"),
                    "executionDate", "2027-01-04",
                    "countedFrom", "2026-12-14")));
  }

  @Test
  void aMissingR16IsKindedWithItsPaymentMonthDeadlineAndCountingDate() {
    var failure =
        new MissingR16(
            YearMonth.of(2026, 11), LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 9));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MISSING_R16,
                failure.slackLine(),
                Map.of(
                    "reportTypes", List.of("R16_FORECASTED_PAYMENTS"),
                    "paymentMonth", "2026-11",
                    "paymentDeadline", "2026-11-16",
                    "countedFrom", "2026-11-09")));
  }

  @Test
  void aFailureReadBackFromItsAuditPayloadIsTheFailureWritten() {
    var written =
        GateFailure.of(new MissingR45(LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 17)));

    assertThat(GateFailure.fromPayload(written.toPayload())).isEqualTo(written);
  }

  @Test
  void theAuditPayloadOfAFailureCarriesItsKindByName() {
    var failure = new NoR45Loaded(LocalDate.of(2026, 11, 18));

    assertThat(GateFailure.of(failure).toPayload())
        .isEqualTo(
            Map.of(
                "kind",
                "NO_R45_LOADED",
                "reason",
                failure.slackLine(),
                "details",
                Map.of("reportTypes", List.of("R45"), "reportDate", "2026-11-18")));
  }
}
