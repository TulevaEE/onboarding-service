package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.TransactionAuditPayloads.putIfPresent;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class NoTradesSuggestedPayload {

  private NoTradesSuggestedPayload() {}

  static Map<String, Object> of(
      TransactionCommand command, FundTransactionInput input, ModeSuggestion noTrades) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put(
        "input", TransactionInputPayloads.serializeInput(input, command.getManualAdjustments()));
    putIfPresent(payload, "cashComment", command.getCashComment());
    TransactionAuditPayloads.putInputAndCashWarnings(payload, input);
    CashSection cash = input.cashSection();
    if (cash != null) {
      payload.put("cash", cash.payload());
    }
    payload.put(ModeSuggestion.PAYLOAD_KEY, noTrades.payload());
    payload.put(
        "summary",
        Map.of(
            "fund", command.getFund().name(),
            "suggestedMode", noTrades.mode().name(),
            "tradeCount", 0,
            "noTradeReason", noTrades.reason()));
    return payload;
  }
}
