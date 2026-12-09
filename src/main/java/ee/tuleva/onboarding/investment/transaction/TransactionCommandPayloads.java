package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PriceDateRule.FRESHEST_PER_INSTRUMENT;
import static ee.tuleva.onboarding.investment.transaction.TransactionAuditPayloads.plain;
import static ee.tuleva.onboarding.investment.transaction.TransactionAuditPayloads.putIfPresent;

import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TransactionCommandPayloads {

  private TransactionCommandPayloads() {}

  static Map<String, Object> noTrades(
      TransactionCommand command, FundTransactionInput input, ModeSuggestion suggestion) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put(
        "input", TransactionInputPayloads.serializeInput(input, command.getManualAdjustments()));
    putIfPresent(payload, "cashComment", command.getCashComment());
    payload.put(ModeSuggestion.PAYLOAD_KEY, suggestion.payload());
    payload.put(
        "summary",
        Map.of(
            "fund", command.getFund().name(),
            "suggestedMode", suggestion.mode().name(),
            "tradeCount", 0,
            "noTradeReason", suggestion.reason()));
    return payload;
  }

  static Map<String, Object> failed(
      TransactionCommand command, @Nullable FundTransactionInput input, RuntimeException e) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("fund", command.getFund().name());
    payload.put("asOfDate", command.getAsOfDate().toString());
    payload.put("manualAdjustments", Map.copyOf(command.getManualAdjustments()));
    putIfPresent(payload, "cash", plain(command.getCash()));
    putIfPresent(payload, "cashComment", command.getCashComment());
    putExcludeIsins(payload, command);
    putVenueOverrides(payload, command);
    if (!command.getPrices().isEmpty()) {
      payload.put("prices", requestedPrices(command.getPrices()));
    }
    AcceptedHoldingDifferences accepted = command.getAcceptedHoldingDifferences();
    if (accepted != null) {
      payload.put(
          "acceptedHoldingDifferences",
          Map.of("isins", accepted.sortedIsins(), "comment", accepted.comment()));
    }
    if (!command.getConfirmedPriceDeviations().isEmpty()) {
      payload.put(
          "confirmedPriceDeviations",
          command.sortedConfirmedPriceDeviations().stream()
              .map(
                  confirmation ->
                      Map.of(
                          "isin",
                          confirmation.isin(),
                          "price",
                          confirmation.price().toPlainString()))
              .toList());
    }
    if (command.getPriceDateRule() != FRESHEST_PER_INSTRUMENT) {
      payload.put("priceDateRule", command.getPriceDateRule().name());
    }
    if (input != null) {
      payload.put(
          "input", TransactionInputPayloads.serializeInput(input, command.getManualAdjustments()));
      if (!input.inputWarnings().isEmpty()) {
        payload.put(
            "calculationWarnings",
            TransactionAuditPayloads.serializeCalculationWarnings(input.inputWarnings()));
      }
    }
    payload.put("exceptionClass", e.getClass().getName());
    putIfPresent(payload, "errorMessage", command.getErrorMessage());
    if (e instanceof TradePrepInputGateException stopped) {
      payload.put("inputGateFailures", stopped.stop().gateFailurePayloads());
    }
    return payload;
  }

  static Map<String, Object> completed(
      TransactionCommand command,
      GateCheck gates,
      FundTransactionInput input,
      CalculationInputs inputReports,
      FundCalculationResult result,
      CalculatedOrders calculated,
      PreTradeCheckResult checks,
      List<Map<String, Object>> settlementWarnings,
      @Nullable ModeSuggestion suggestion) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put(
        "input", TransactionInputPayloads.serializeInput(input, command.getManualAdjustments()));
    payload.put(CalculationInputs.KEY, inputReports.payload());
    putIfPresent(payload, "cashComment", command.getCashComment());
    CashSection cash = input.cashSection();
    if (cash != null) {
      payload.put("cash", cash.payload());
    }
    putExcludeIsins(payload, command);
    putVenueOverrides(payload, command);
    if (!gates.priceOverrides().isEmpty()) {
      payload.put(
          "priceOverrides",
          gates.priceOverrides().stream().map(TransactionCommandPayloads::priceOverride).toList());
    }
    AcceptedHoldingDifferences accepted = command.getAcceptedHoldingDifferences();
    if (accepted != null) {
      payload.put(
          "acceptedHoldingDifferences",
          acceptedDifferences(accepted.comment(), gates.acceptedDifferences()));
    }
    if (!gates.confirmedPriceDeviations().isEmpty()) {
      payload.put(
          "confirmedPriceDeviations",
          gates.confirmedPriceDeviations().stream()
              .map(TransactionCommandPayloads::confirmedDeviation)
              .toList());
    }
    if (gates.pricing() instanceof TradePrepPricing.OnCommonDate onCommonDate) {
      payload.put("commonPriceDate", onCommonDate.date().toString());
    }
    List<Map<String, Object>> positionDatePrices = positionDatePrices(gates.pricing());
    if (!positionDatePrices.isEmpty()) {
      payload.put("positionDatePrices", positionDatePrices);
    }
    payload.put(
        "output",
        TransactionAuditPayloads.serializeTrades(
            result.trades(),
            ordersByIsin(calculated),
            calculated.priceResolutions(),
            calculated.droppedSales()));
    if (!calculated.sizedSales().isEmpty()) {
      payload.put("sizedSales", calculated.sizedSales().stream().map(SizedSale::payload).toList());
    }
    payload.put(
        "priceResolutions",
        TransactionAuditPayloads.serializePriceResolutions(calculated.priceResolutions()));
    payload.put("settlementWarnings", settlementWarnings);
    payload.put(
        "calculationWarnings",
        TransactionAuditPayloads.serializeCalculationWarnings(
            Stream.concat(
                    result.warnings().stream(),
                    cash == null ? Stream.empty() : cash.warnings().stream())
                .toList()));
    payload.put("modelDrift", TransactionAuditPayloads.serializeModelDrift(input, result));
    payload.put(PreTradeCheckResult.PAYLOAD_KEY, checks.payload());
    if (suggestion != null) {
      payload.put(ModeSuggestion.PAYLOAD_KEY, suggestion.payload());
    }
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("fund", command.getFund().name());
    summary.put("mode", result.mode().name());
    TransactionMode requestedMode = command.getMode();
    if (requestedMode != null) {
      summary.put("requestedMode", requestedMode.name());
    }
    if (suggestion != null) {
      summary.put("suggestedMode", suggestion.mode().name());
    }
    summary.put("tradeCount", calculated.orders().size());
    putIfPresent(summary, "netInvestable", plain(result.netInvestable()));
    putIfPresent(summary, "noTradeReason", noTradeReason(result, calculated));
    payload.put("summary", summary);
    return payload;
  }

  private static @Nullable String noTradeReason(
      FundCalculationResult result, CalculatedOrders calculated) {
    if (!calculated.orders().isEmpty() || calculated.droppedSales().isEmpty()) {
      return result.noTradeReason();
    }
    return "No trades: mode=%s, reason=%s, isins=%s"
        .formatted(
            result.mode().name(),
            TransactionAuditPayloads.NO_UNITS_THE_FUND_MAY_SELL,
            calculated.droppedSales().stream().sorted().toList());
  }

  private static Map<String, TransactionOrder> ordersByIsin(CalculatedOrders calculated) {
    Map<String, TransactionOrder> map = new LinkedHashMap<>();
    calculated.orders().forEach(order -> map.put(order.getInstrumentIsin(), order));
    return map;
  }

  private static void putExcludeIsins(Map<String, Object> payload, TransactionCommand command) {
    if (!command.getExcludeIsins().isEmpty()) {
      payload.put("excludeIsins", command.sortedExcludeIsins());
    }
  }

  private static void putVenueOverrides(Map<String, Object> payload, TransactionCommand command) {
    if (!command.getVenueOverrides().isEmpty()) {
      payload.put(
          "venueOverrides",
          command.sortedVenueOverrides().stream()
              .map(override -> Map.of("isin", override.isin(), "venue", override.venue().name()))
              .toList());
    }
  }

  private static List<Map<String, Object>> requestedPrices(List<PriceOverride> prices) {
    return prices.stream().map(TransactionCommandPayloads::requestedPrice).toList();
  }

  private static Map<String, Object> priceOverride(UsedPriceOverride used) {
    Map<String, Object> map = requestedPrice(used.override());
    map.put("neededByGate", used.need().neededByGate());
    map.put("deviationCheck", used.deviationCheck().name());
    ResolvedPrice indexPrice = used.indexPrice();
    if (indexPrice != null) {
      putIfPresent(map, "indexPrice", plain(indexPrice.usedPrice()));
      putIfPresent(
          map,
          "indexPriceDate",
          indexPrice.priceDate() == null ? null : indexPrice.priceDate().toString());
    }
    return map;
  }

  private static Map<String, Object> requestedPrice(PriceOverride price) {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("isin", price.isin());
    map.put("price", price.price().toPlainString());
    map.put("comment", price.comment());
    return map;
  }

  private static Map<String, Object> acceptedDifferences(
      String comment, List<AcceptedHoldingDifference> differences) {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("comment", comment);
    map.put(
        "instruments",
        differences.stream().map(TransactionCommandPayloads::acceptedDifference).toList());
    return map;
  }

  private static Map<String, Object> acceptedDifference(AcceptedHoldingDifference difference) {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("isin", difference.isin());
    map.put("neededByGate", difference.need().neededByGate());
    putIfPresent(map, "registryQuantity", plain(difference.registryQuantity()));
    putIfPresent(map, "reportQuantity", plain(difference.reportQuantity()));
    return map;
  }

  private static List<Map<String, Object>> positionDatePrices(TradePrepPricing pricing) {
    return pricing.prices().entrySet().stream()
        .filter(entry -> entry.getValue() instanceof TradePrepPrice.IndexAdjustedPrice)
        .sorted(Map.Entry.comparingByKey())
        .map(entry -> entry.getValue().resolution(entry.getKey()))
        .toList();
  }

  private static Map<String, Object> confirmedDeviation(PriceDeviation deviation) {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("isin", deviation.isin());
    map.put("manualPrice", deviation.manualPrice().toPlainString());
    map.put("lastIndexPrice", deviation.lastIndexPrice().toPlainString());
    map.put("lastIndexPriceDate", deviation.lastIndexPriceDate().toString());
    map.put("gapPercent", deviation.gapPercent());
    return map;
  }
}
