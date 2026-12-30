package ee.tuleva.onboarding.investment.transaction;

import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

class TransactionAuditPayloads {

  static final String NO_UNITS_THE_FUND_MAY_SELL = "noUnitsTheFundMaySell";

  private TransactionAuditPayloads() {}

  static List<Map<String, Object>> serializeCalculationWarnings(List<CalculationWarning> warnings) {
    return warnings.stream()
        .map(
            warning -> {
              Map<String, Object> map = new LinkedHashMap<>();
              putIfPresent(map, "type", warning.type().name());
              putIfPresent(map, "message", warning.message());
              return map;
            })
        .toList();
  }

  static Map<String, Object> serializeModelDrift(
      FundTransactionInput input, FundCalculationResult result) {
    Map<String, BigDecimal> targetWeights =
        targetWeights(input.modelWeights(), input.netAssetValue(), result.netInvestable());
    Map<String, BigDecimal> weightsAfter = new LinkedHashMap<>();
    result.trades().forEach(trade -> weightsAfter.put(trade.isin(), trade.projectedWeight()));

    List<Map<String, Object>> positions = new ArrayList<>();
    BigDecimal totalBefore = ZERO;
    BigDecimal totalAfter = ZERO;
    for (PositionSnapshot position : input.positions()) {
      BigDecimal target = targetWeights.getOrDefault(position.isin(), ZERO);
      BigDecimal before = currentWeight(position, input.netAssetValue());
      BigDecimal after = weightsAfter.get(position.isin());
      Map<String, Object> map = new LinkedHashMap<>();
      putIfPresent(map, "isin", position.isin());
      putIfPresent(map, "targetWeight", plain(target));
      putIfPresent(map, "weightBefore", plain(before));
      putIfPresent(map, "weightAfter", plain(after));
      if (before != null) {
        BigDecimal driftBefore = before.subtract(target);
        putIfPresent(map, "driftBefore", plain(driftBefore));
        totalBefore = totalBefore.add(driftBefore.abs());
      }
      if (after != null) {
        BigDecimal driftAfter = after.subtract(target);
        putIfPresent(map, "driftAfter", plain(driftAfter));
        totalAfter = totalAfter.add(driftAfter.abs());
      }
      positions.add(map);
    }
    input
        .excludedPositions()
        .forEach(position -> positions.add(excludedPosition(position, input.netAssetValue())));

    Map<String, Object> drift = new LinkedHashMap<>();
    putIfPresent(drift, "totalAbsoluteDriftBefore", plain(totalBefore));
    putIfPresent(drift, "totalAbsoluteDriftAfter", plain(totalAfter));
    putIfPresent(drift, "positions", positions);
    return drift;
  }

  private static Map<String, Object> excludedPosition(
      PositionSnapshot position, BigDecimal netAssets) {
    BigDecimal weight = currentWeight(position, netAssets);
    Map<String, Object> map = new LinkedHashMap<>();
    putIfPresent(map, "isin", position.isin());
    map.put("excluded", true);
    putIfPresent(map, "weightBefore", plain(weight));
    putIfPresent(map, "weightAfter", plain(weight));
    return map;
  }

  private static Map<String, BigDecimal> targetWeights(
      List<ModelWeight> modelWeights, BigDecimal netAssets, BigDecimal netInvestable) {
    if (netAssets.signum() <= 0) {
      return Map.of();
    }
    BigDecimal totalWeight =
        modelWeights.stream().map(ModelWeight::weight).reduce(ZERO, BigDecimal::add);
    BigDecimal normalizer = totalWeight.signum() == 0 ? BigDecimal.ONE : totalWeight;
    Map<String, BigDecimal> map = new LinkedHashMap<>();
    modelWeights.forEach(
        weight ->
            map.put(
                weight.isin(),
                weight
                    .weight()
                    .divide(normalizer, 10, RoundingMode.HALF_UP)
                    .multiply(netInvestable)
                    .divide(netAssets, 6, RoundingMode.HALF_UP)));
    return map;
  }

  static List<Map<String, Object>> serializeTrades(
      List<TradeCalculation> trades,
      Map<String, TransactionOrder> ordersByIsin,
      Map<String, @Nullable TradePrepPrice> priceResolutions,
      List<String> droppedSales) {
    return trades.stream()
        .map(
            trade -> {
              TransactionOrder order = ordersByIsin.get(trade.isin());
              Map<String, Object> map =
                  serializeTrade(trade, order, priceResolutions.get(trade.isin()));
              if (order == null && droppedSales.contains(trade.isin())) {
                map.put("dropped", true);
                map.put("droppedReason", NO_UNITS_THE_FUND_MAY_SELL);
              }
              return map;
            })
        .toList();
  }

  private static Map<String, Object> serializeTrade(
      TradeCalculation trade, @Nullable TransactionOrder order, @Nullable TradePrepPrice price) {
    Map<String, Object> map = new LinkedHashMap<>();
    putIfPresent(map, "isin", trade.isin());
    putIfPresent(map, "tradeAmount", plain(trade.tradeAmount()));
    putIfPresent(map, "projectedWeight", plain(trade.projectedWeight()));
    if (price != null) {
      price.describe(map);
    }
    putIfPresent(
        map, "limitStatus", trade.limitStatus() == null ? null : trade.limitStatus().name());
    if (order != null) {
      putIfPresent(map, "quantity", plain(order.getOrderQuantity()));
      putIfPresent(
          map,
          "side",
          order.getTransactionType() == null ? null : order.getTransactionType().name());
      putIfPresent(
          map, "venue", order.getOrderVenue() == null ? null : order.getOrderVenue().name());
      putIfPresent(
          map,
          "instrumentType",
          order.getInstrumentType() == null ? null : order.getInstrumentType().name());
    }
    return map;
  }

  static List<Map<String, Object>> serializeSettlementWarnings(
      List<SettlementTimingWarning> warnings) {
    return warnings.stream().map(TransactionAuditPayloads::serializeSettlementWarning).toList();
  }

  private static Map<String, Object> serializeSettlementWarning(SettlementTimingWarning warning) {
    Map<String, Object> map = new LinkedHashMap<>();
    putIfPresent(map, "type", warning.type() == null ? null : warning.type().name());
    putIfPresent(map, "fund", warning.fund() == null ? null : warning.fund().name());
    putIfPresent(
        map,
        "sellSettlementDate",
        warning.sellSettlementDate() == null ? null : warning.sellSettlementDate().toString());
    putIfPresent(
        map,
        "deadlineDate",
        warning.deadlineDate() == null ? null : warning.deadlineDate().toString());
    putIfPresent(map, "message", warning.message());
    return map;
  }

  static List<Map<String, Object>> serializePriceResolutions(
      Map<String, @Nullable TradePrepPrice> priceResolutions) {
    return priceResolutions.entrySet().stream()
        .map(entry -> serializePriceResolution(entry.getKey(), entry.getValue()))
        .toList();
  }

  private static Map<String, Object> serializePriceResolution(
      String isin, @Nullable TradePrepPrice price) {
    return price == null ? Map.of("isin", isin) : price.resolution(isin);
  }

  @Nullable
  private static BigDecimal currentWeight(PositionSnapshot position, BigDecimal netAssets) {
    if (netAssets.signum() <= 0 || position.marketValue() == null) {
      return null;
    }
    return position.marketValue().divide(netAssets, 6, RoundingMode.HALF_UP);
  }

  static void putInputAndCashWarnings(Map<String, Object> payload, FundTransactionInput input) {
    List<CalculationWarning> warnings =
        Stream.concat(input.inputWarnings().stream(), cashWarnings(input)).toList();
    if (!warnings.isEmpty()) {
      payload.put("calculationWarnings", serializeCalculationWarnings(warnings));
    }
  }

  static Stream<CalculationWarning> cashWarnings(FundTransactionInput input) {
    CashSection cash = input.cashSection();
    return cash == null ? Stream.empty() : cash.warnings().stream();
  }

  static void putIfPresent(Map<String, Object> map, String key, @Nullable Object value) {
    if (value != null) {
      map.put(key, value);
    }
  }

  @Nullable
  static String plain(@Nullable BigDecimal value) {
    return value == null ? null : value.toPlainString();
  }

  static String normalised(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }
}
