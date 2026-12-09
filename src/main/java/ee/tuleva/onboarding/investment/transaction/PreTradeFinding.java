package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.PASS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record PreTradeFinding(
    PreTradeCheck check,
    PreTradeFindingKind kind,
    PreTradeSeverity severity,
    @Nullable String isin,
    String text) {

  static PreTradeFinding passed(PreTradeCheck check, PreTradeFindingKind kind, String text) {
    return new PreTradeFinding(check, kind, PASS, null, text);
  }

  static PreTradeFinding warning(PreTradeCheck check, PreTradeFindingKind kind, String text) {
    return new PreTradeFinding(check, kind, WARNING, null, text);
  }

  static PreTradeFinding error(PreTradeCheck check, PreTradeFindingKind kind, String text) {
    return new PreTradeFinding(check, kind, ERROR, null, text);
  }

  static PreTradeFinding warning(
      PreTradeCheck check, PreTradeFindingKind kind, @Nullable String isin, String text) {
    return new PreTradeFinding(check, kind, WARNING, isin, text);
  }

  static PreTradeFinding error(
      PreTradeCheck check, PreTradeFindingKind kind, @Nullable String isin, String text) {
    return new PreTradeFinding(check, kind, ERROR, isin, text);
  }

  boolean is(PreTradeSeverity wanted) {
    return severity == wanted;
  }

  Map<String, Object> payload() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("check", check.code());
    map.put("kind", kind.name());
    map.put("severity", severity.name());
    if (isin != null) {
      map.put("isin", isin);
    }
    map.put("text", text);
    return map;
  }

  static PreTradeFinding fromPayload(Map<?, ?> payload) {
    Object isin = payload.get("isin");
    return new PreTradeFinding(
        checkOfCode(String.valueOf(payload.get("check"))),
        PreTradeFindingKind.valueOf(String.valueOf(payload.get("kind"))),
        PreTradeSeverity.valueOf(String.valueOf(payload.get("severity"))),
        isin == null ? null : String.valueOf(isin),
        String.valueOf(payload.get("text")));
  }

  private static PreTradeCheck checkOfCode(String code) {
    return Arrays.stream(PreTradeCheck.values())
        .filter(check -> check.code().equals(code))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Unknown pre-trade check: code=" + code));
  }
}
