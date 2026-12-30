package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.BELOW_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DISTANCE_FROM_MODEL;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DUPLICATES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.ORDER_SIZE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ANOTHER_OPEN_BATCH;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.BELOW_MINIMUM_TRADE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.MODEL_DISTANCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PreTradeCheckResultTest {

  private static final List<PreTradeFinding> FINDINGS =
      List.of(
          PreTradeFinding.passed(
              DISTANCE_FROM_MODEL, MODEL_DISTANCE, "Distance from model 3.00 → 1.00 pp"),
          PreTradeFinding.warning(
              ORDER_SIZE, BELOW_MINIMUM_TRADE, "IE00000000A1", "below the minimum trade"),
          PreTradeFinding.error(DUPLICATES, ANOTHER_OPEN_BATCH, null, "another open batch"));

  @Test
  void theFindingsRecordedInACalculationSnapshot_readBackAsTheyWere() {
    var result =
        new PreTradeCheckResult(
            FINDINGS,
            new ModelDistance(new BigDecimal("0.03"), new BigDecimal("0.01")),
            new CashAfterTrades(new BigDecimal("80000"), BELOW_RESERVE_SOFT));

    var snapshot = new HashMap<String, Object>(Map.of("summary", Map.of()));
    snapshot.put("preTradeChecks", result.payload());

    assertThat(PreTradeCheckResult.recordedIn(snapshot)).contains(FINDINGS);
    assertThat(PreTradeCheckResult.cashAfterTradesRecordedIn(snapshot))
        .contains(new BigDecimal("80000"));
    assertThat(result.payload())
        .containsEntry("errors", 1)
        .containsEntry("warnings", 1)
        .containsEntry(
            "distanceFromModel",
            Map.of("beforePercentagePoints", "3.00", "afterPercentagePoints", "1.00"))
        .containsEntry("cashAfterTrades", Map.of("amount", "80000", "level", "BELOW_RESERVE_SOFT"));
  }

  @Test
  void aSnapshotWithoutPreTradeChecks_hasNoneOnRecord() {
    assertThat(PreTradeCheckResult.recordedIn(null)).isEmpty();
    assertThat(PreTradeCheckResult.recordedIn(Map.of("summary", Map.of()))).isEmpty();
    assertThat(PreTradeCheckResult.recordedIn(Map.of("preTradeChecks", Map.of()))).isEmpty();
    assertThat(PreTradeCheckResult.cashAfterTradesRecordedIn(null)).isEmpty();
    assertThat(PreTradeCheckResult.cashAfterTradesRecordedIn(Map.of("summary", Map.of())))
        .isEmpty();
    assertThat(PreTradeCheckResult.cashAfterTradesRecordedIn(Map.of("preTradeChecks", Map.of())))
        .isEmpty();
  }

  @Test
  void aRecordedFindingOfAnUnknownCheck_isRefusedRatherThanRead() {
    assertThatThrownBy(
            () ->
                PreTradeFinding.fromPayload(
                    Map.of(
                        "check", "C9",
                        "kind", "MODEL_DISTANCE",
                        "severity", "PASS",
                        "text", "x")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
