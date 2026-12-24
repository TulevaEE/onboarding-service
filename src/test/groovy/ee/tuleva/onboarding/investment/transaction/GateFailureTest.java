package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.HOLDING_MISMATCH;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MANUAL_PRICE_DEVIATES;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_INDEX_LEVELS;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_PEVA_RAVA_REPORTS;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_POSITION_REPORT;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_PRICES;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_R16;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.MISSING_R45;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.NO_COMMON_PRICE_DATE;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.NO_FUND_PRICE_ON_POSITION_DATE;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.NO_R45_LOADED;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.NO_REGISTRY_HOLDINGS;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.NO_REPORT_SECURITIES;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.STALE_POSITION_REPORT;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.UNQUANTIFIED_REPORT_HOLDINGS;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.transaction.InputGateFailure.HoldingMismatch;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.ManualPriceDeviates;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingIndexLevels;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPevaRavaReports;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPrices;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR16;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR45;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoCommonPriceDate;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoFundPriceOnPositionDate;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoRegistryHoldings;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoReportSecurities;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.StalePositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.UnquantifiedReportHoldings;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GateFailureTest {

  private static final LocalDate NOV_17 = LocalDate.of(2026, 11, 17);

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
  void missingPricesAreKindedWithTheInstrumentsWithoutAPrice() {
    var failure = new MissingPrices(List.of("IE00TEST0001", "IE00TEST0002"));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MISSING_PRICES,
                failure.slackLine(),
                Map.of("isins", List.of("IE00TEST0001", "IE00TEST0002"))));
  }

  @Test
  void aDeviatingManualPriceIsKindedWithBothPricesTheIndexPriceDateAndTheGap() {
    var failure =
        new ManualPriceDeviates(
            List.of(
                new PriceDeviation(
                    "IE00TEST0001", new BigDecimal("33.50"), new BigDecimal("31.25"), NOV_17)),
            List.of(new PriceDeviationConfirmation("IE00TEST0001", new BigDecimal("33.40"))));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MANUAL_PRICE_DEVIATES,
                failure.slackLine(),
                Map.of(
                    "deviations",
                    List.of(
                        Map.of(
                            "isin", "IE00TEST0001",
                            "manualPrice", "33.50",
                            "lastIndexPrice", "31.25",
                            "lastIndexPriceDate", "2026-11-17",
                            "gapPercent", "7.2")),
                    "confirmationsAtAnotherPrice",
                    List.of(Map.of("isin", "IE00TEST0001", "price", "33.40")))));
  }

  @Test
  void missingIndexLevelsAreKindedWithEachInstrumentItsIndexAndTheDay() {
    var failure =
        new MissingIndexLevels(
            List.of(new MissingIndexLevel("IE00TEST0001", "MSCI_TEST_INDEX", NOV_17)));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                MISSING_INDEX_LEVELS,
                failure.slackLine(),
                Map.of(
                    "levels",
                    List.of(
                        Map.of(
                            "isin", "IE00TEST0001",
                            "indexKey", "MSCI_TEST_INDEX",
                            "date", "2026-11-17")))));
  }

  @Test
  void noFundPriceOnThePositionDateIsKindedWithTheInstrumentsAndTheDay() {
    var failure = new NoFundPriceOnPositionDate(List.of("IE00TEST0001"), NOV_17);

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                NO_FUND_PRICE_ON_POSITION_DATE,
                failure.slackLine(),
                Map.of("isins", List.of("IE00TEST0001"), "positionDate", "2026-11-17")));
  }

  @Test
  void noCommonPriceDateIsKindedWithTheDaysSearched() {
    var failure = new NoCommonPriceDate(LocalDate.of(2026, 11, 10), NOV_17);

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                NO_COMMON_PRICE_DATE,
                failure.slackLine(),
                Map.of("from", "2026-11-10", "to", "2026-11-17")));
  }

  @Test
  void aHoldingMismatchIsKindedWithTheRegistryAndReportQuantitiesOnThePositionDate() {
    var failure =
        new HoldingMismatch(
            "IE00TEST0001", NOV_17, new BigDecimal("1200.000"), new BigDecimal("1150.000"));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                HOLDING_MISMATCH,
                failure.slackLine(),
                Map.of(
                    "isin", "IE00TEST0001",
                    "positionDate", "2026-11-17",
                    "registryQuantity", "1200.000",
                    "reportQuantity", "1150.000")));
  }

  @Test
  void aHoldingOnlyTheReportShowsIsKindedWithoutARegistryQuantity() {
    var failure = new HoldingMismatch("IE00TEST0001", NOV_17, null, new BigDecimal("1150.000"));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                HOLDING_MISMATCH,
                failure.slackLine(),
                Map.of(
                    "isin", "IE00TEST0001",
                    "positionDate", "2026-11-17",
                    "reportQuantity", "1150.000")));
  }

  @Test
  void aHoldingOnlyTheRegistryShowsIsKindedWithoutAReportQuantity() {
    var failure = new HoldingMismatch("IE00TEST0001", NOV_17, new BigDecimal("1200.000"), null);

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                HOLDING_MISMATCH,
                failure.slackLine(),
                Map.of(
                    "isin", "IE00TEST0001",
                    "positionDate", "2026-11-17",
                    "registryQuantity", "1200.000")));
  }

  @Test
  void noRegistryHoldingsAreKindedWithThePositionDate() {
    var failure = new NoRegistryHoldings(NOV_17);

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                NO_REGISTRY_HOLDINGS, failure.slackLine(), Map.of("positionDate", "2026-11-17")));
  }

  @Test
  void reportHoldingsWithoutAQuantityAreKindedWithTheInstrumentsAndThePositionDate() {
    var failure = new UnquantifiedReportHoldings(NOV_17, List.of("IE00TEST0001"));

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                UNQUANTIFIED_REPORT_HOLDINGS,
                failure.slackLine(),
                Map.of("isins", List.of("IE00TEST0001"), "positionDate", "2026-11-17")));
  }

  @Test
  void aReportWithoutSecuritiesIsKindedWithThePositionDate() {
    var failure = new NoReportSecurities(NOV_17);

    assertThat(GateFailure.of(failure))
        .isEqualTo(
            new GateFailure(
                NO_REPORT_SECURITIES, failure.slackLine(), Map.of("positionDate", "2026-11-17")));
  }

  @Test
  void aHoldingMismatchReadBackFromItsAuditPayloadIsTheFailureWritten() {
    var written =
        GateFailure.of(
            new HoldingMismatch(
                "IE00TEST0001", NOV_17, new BigDecimal("1200.000"), new BigDecimal("1150.000")));

    assertThat(GateFailure.fromPayload(written.toPayload())).isEqualTo(written);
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
