package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record PreTradeCheckResult(
    List<PreTradeFinding> findings,
    @Nullable ModelDistance distanceFromModel,
    @Nullable CashAfterTrades cashAfterTrades) {

  static final String PAYLOAD_KEY = "preTradeChecks";
  private static final String FINDINGS = "findings";
  private static final String DISTANCE_FROM_MODEL = "distanceFromModel";
  private static final String CASH_AFTER_TRADES = "cashAfterTrades";

  public PreTradeCheckResult {
    findings = List.copyOf(findings);
  }

  public List<PreTradeFinding> errors() {
    return findings.stream().filter(finding -> finding.is(ERROR)).toList();
  }

  public List<PreTradeFinding> warnings() {
    return findings.stream().filter(finding -> finding.is(WARNING)).toList();
  }

  Map<String, Object> payload() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("errors", errors().size());
    map.put("warnings", warnings().size());
    if (distanceFromModel != null) {
      map.put(DISTANCE_FROM_MODEL, distanceFromModel.payload());
    }
    if (cashAfterTrades != null) {
      map.put(CASH_AFTER_TRADES, cashAfterTrades.payload());
    }
    map.put(FINDINGS, findings.stream().map(PreTradeFinding::payload).toList());
    return map;
  }

  static Optional<ModelDistance> distanceRecordedIn(@Nullable Map<String, Object> snapshot) {
    if (snapshot == null || !(snapshot.get(PAYLOAD_KEY) instanceof Map<?, ?> checks)) {
      return Optional.empty();
    }
    return ModelDistance.fromPayload(checks.get(DISTANCE_FROM_MODEL));
  }

  static Optional<BigDecimal> cashAfterTradesRecordedIn(@Nullable Map<String, Object> snapshot) {
    if (snapshot == null || !(snapshot.get(PAYLOAD_KEY) instanceof Map<?, ?> checks)) {
      return Optional.empty();
    }
    return CashAfterTrades.amountIn(checks.get(CASH_AFTER_TRADES));
  }

  static Optional<List<PreTradeFinding>> recordedIn(@Nullable Map<String, Object> snapshot) {
    if (snapshot == null
        || !(snapshot.get(PAYLOAD_KEY) instanceof Map<?, ?> checks)
        || !(checks.get(FINDINGS) instanceof List<?> recorded)) {
      return Optional.empty();
    }
    return Optional.of(
        recorded.stream()
            .filter(Map.class::isInstance)
            .map(entry -> PreTradeFinding.fromPayload((Map<?, ?>) entry))
            .toList());
  }
}
