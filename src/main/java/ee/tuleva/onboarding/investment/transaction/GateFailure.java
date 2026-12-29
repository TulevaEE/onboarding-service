package ee.tuleva.onboarding.investment.transaction;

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
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.REGISTER_NOT_REFRESHED;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.STALE_POSITION_REPORT;
import static ee.tuleva.onboarding.investment.transaction.InputGateFailureKind.UNQUANTIFIED_REPORT_HOLDINGS;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.HoldingMismatch;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.ManualPriceDeviates;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingIndexLevels;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPevaRavaReports;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPrices;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR16;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR45;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoCommonPriceDate;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoFundPriceOnPositionDate;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoRegistryHoldings;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoReportSecurities;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.RegisterNotRefreshed;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.StalePositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.UnquantifiedReportHoldings;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public record GateFailure(InputGateFailureKind kind, String reason, Map<String, Object> details) {

  private static final String KIND = "kind";
  private static final String REASON = "reason";
  private static final String DETAILS = "details";
  private static final String ISIN = "isin";
  private static final String ISINS = "isins";
  private static final String POSITION_DATE = "positionDate";

  public GateFailure {
    details = Map.copyOf(details);
  }

  static GateFailure of(InputGateFailure failure) {
    return switch (failure) {
      case StalePositionReport stale ->
          reportMissing(
              STALE_POSITION_REPORT,
              stale,
              Map.of(
                  "latestReportDate", stale.latestReportDate().toString(),
                  "requiredReportDate", stale.requiredReportDate().toString()));
      case MissingPositionReport missing ->
          reportMissing(
              MISSING_POSITION_REPORT,
              missing,
              Map.of("requiredReportDate", missing.requiredReportDate().toString()));
      case MissingR45 missing ->
          reportMissing(
              MISSING_R45,
              missing,
              Map.of(
                  "reportDate", missing.reportDate().toString(),
                  "latestReportDate", missing.latestReportDate().toString()));
      case NoR45Loaded missing ->
          reportMissing(
              NO_R45_LOADED, missing, Map.of("reportDate", missing.reportDate().toString()));
      case MissingPevaRavaReports missing ->
          reportMissing(
              MISSING_PEVA_RAVA_REPORTS,
              missing,
              Map.of(
                  "executionDate", missing.executionDate().toString(),
                  "countedFrom", missing.countedFrom().toString()));
      case MissingR16 missing ->
          reportMissing(
              MISSING_R16,
              missing,
              Map.of(
                  "paymentMonth", missing.paymentMonth().toString(),
                  "paymentDeadline", missing.paymentDeadline().toString(),
                  "countedFrom", missing.countedFrom().toString()));
      case MissingPrices missing ->
          new GateFailure(MISSING_PRICES, missing.slackLine(), Map.of(ISINS, missing.isins()));
      case ManualPriceDeviates deviates ->
          new GateFailure(
              MANUAL_PRICE_DEVIATES,
              deviates.slackLine(),
              Map.of(
                  "deviations",
                  deviates.deviations().stream().map(GateFailure::deviationDetails).toList(),
                  "confirmationsAtAnotherPrice",
                  deviates.confirmationsAtAnotherPrice().stream()
                      .map(GateFailure::confirmationDetails)
                      .toList()));
      case MissingIndexLevels missing ->
          new GateFailure(
              MISSING_INDEX_LEVELS,
              missing.slackLine(),
              Map.of("levels", missing.levels().stream().map(GateFailure::levelDetails).toList()));
      case NoFundPriceOnPositionDate missing ->
          new GateFailure(
              NO_FUND_PRICE_ON_POSITION_DATE,
              missing.slackLine(),
              Map.of(ISINS, missing.isins(), POSITION_DATE, missing.positionDate().toString()));
      case NoCommonPriceDate missing ->
          new GateFailure(
              NO_COMMON_PRICE_DATE,
              missing.slackLine(),
              Map.of("from", missing.from().toString(), "to", missing.to().toString()));
      case HoldingMismatch mismatch ->
          new GateFailure(HOLDING_MISMATCH, mismatch.slackLine(), mismatchDetails(mismatch));
      case RegisterNotRefreshed notRefreshed ->
          new GateFailure(REGISTER_NOT_REFRESHED, notRefreshed.slackLine(), Map.of());
      case NoRegistryHoldings missing ->
          new GateFailure(
              NO_REGISTRY_HOLDINGS,
              missing.slackLine(),
              Map.of(POSITION_DATE, missing.positionDate().toString()));
      case UnquantifiedReportHoldings missing ->
          new GateFailure(
              UNQUANTIFIED_REPORT_HOLDINGS,
              missing.slackLine(),
              Map.of(ISINS, missing.isins(), POSITION_DATE, missing.positionDate().toString()));
      case NoReportSecurities missing ->
          new GateFailure(
              NO_REPORT_SECURITIES,
              missing.slackLine(),
              Map.of(POSITION_DATE, missing.positionDate().toString()));
    };
  }

  private static Map<String, Object> deviationDetails(PriceDeviation deviation) {
    return Map.of(
        ISIN,
        deviation.isin(),
        "manualPrice",
        deviation.manualPrice().toPlainString(),
        "lastIndexPrice",
        deviation.lastIndexPrice().toPlainString(),
        "lastIndexPriceDate",
        deviation.lastIndexPriceDate().toString(),
        "gapPercent",
        deviation.gapPercent());
  }

  private static Map<String, Object> confirmationDetails(PriceDeviationConfirmation confirmation) {
    return Map.of(ISIN, confirmation.isin(), "price", confirmation.price().toPlainString());
  }

  private static Map<String, Object> levelDetails(MissingIndexLevel level) {
    return Map.of(
        ISIN, level.isin(), "indexKey", level.indexKey(), "date", level.date().toString());
  }

  private static Map<String, Object> mismatchDetails(HoldingMismatch mismatch) {
    Map<String, Object> details = new HashMap<>();
    details.put(ISIN, mismatch.isin());
    details.put(POSITION_DATE, mismatch.positionDate().toString());
    Optional.ofNullable(mismatch.registryQuantity())
        .ifPresent(quantity -> details.put("registryQuantity", quantity.toPlainString()));
    Optional.ofNullable(mismatch.reportQuantity())
        .ifPresent(quantity -> details.put("reportQuantity", quantity.toPlainString()));
    return details;
  }

  @SuppressWarnings("unchecked")
  static GateFailure fromPayload(Map<String, Object> payload) {
    return new GateFailure(
        InputGateFailureKind.valueOf((String) required(payload, KIND)),
        (String) required(payload, REASON),
        (Map<String, Object>) required(payload, DETAILS));
  }

  private static Object required(Map<String, Object> payload, String key) {
    return requireNonNull(
        payload.get(key), () -> "Gate failure payload without a field: key=" + key);
  }

  Map<String, Object> toPayload() {
    return Map.of(KIND, kind.name(), REASON, reason, DETAILS, details);
  }

  private static GateFailure reportMissing(
      InputGateFailureKind kind, MissingReport failure, Map<String, String> dates) {
    Map<String, Object> details = new HashMap<>(dates);
    details.put(
        "reportTypes",
        TradePrepInputs.missingInputs(failure).stream().map(ReportType::name).toList());
    return new GateFailure(kind, failure.slackLine(), details);
  }
}
