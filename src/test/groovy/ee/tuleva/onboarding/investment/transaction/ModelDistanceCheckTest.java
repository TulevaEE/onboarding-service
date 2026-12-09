package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.LimitStatus.HARD_LIMIT_CAPPED;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.HARD_LIMIT_EXCEEDED;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DISTANCE_FROM_MODEL;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.BOUGHT_ABOVE_TARGET;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.MODEL_DISTANCE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_B;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_C;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.holding;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.model;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ModelDistanceCheckTest {

  private static final List<ModelWeight> SIXTY_FORTY = model(FUND_A, "0.60", FUND_B, "0.40");

  @Test
  void aBuyOfTheUnderweightFund_shrinksTheDistanceFromTheModel_andPasses() {
    var input = holding(Map.of(FUND_A, "620000", FUND_B, "330000"), "50000").build();
    var orders = List.of(etf(BUY, FUND_B, "50000").build());

    var outcome = check(input, SIXTY_FORTY, orders);

    assertThat(outcome.distance().payload())
        .isEqualTo(Map.of("beforePercentagePoints", "7.00", "afterPercentagePoints", "2.00"));
    assertThat(outcome.findings())
        .containsExactly(
            PreTradeFinding.passed(
                DISTANCE_FROM_MODEL, MODEL_DISTANCE, "Distance from model 7.00 → 2.00 pp"));
  }

  @Test
  void aBuyOfAFundAlreadyAboveItsTarget_keepsTheDistance_andWarnsOfThatBuy() {
    var input = holding(Map.of(FUND_A, "620000", FUND_B, "330000"), "50000").build();
    var orders = List.of(etf(BUY, FUND_A, "50000").build());

    var outcome = check(input, SIXTY_FORTY, orders);

    assertThat(outcome.findings())
        .containsExactly(
            PreTradeFinding.passed(
                DISTANCE_FROM_MODEL, MODEL_DISTANCE, "Distance from model 7.00 → 7.00 pp"),
            PreTradeFinding.warning(
                DISTANCE_FROM_MODEL,
                BOUGHT_ABOVE_TARGET,
                FUND_A,
                "IE00000000A1 is bought although it is already at or above its target weight:"
                    + " 62.00% → 67.00%, target 60.00%"));
  }

  @Test
  void aModelFundNotHeldYet_countsInTheDistance_andBuyingItClearsIt() {
    var input = holding(Map.of(FUND_A, "500000", FUND_B, "400000"), "100000").build();
    var weights = model(FUND_A, "0.50", FUND_B, "0.40", FUND_C, "0.10");
    var orders = List.of(etf(BUY, FUND_C, "100000").build());

    var outcome = check(input, weights, orders);

    assertThat(outcome.findings())
        .containsExactly(
            PreTradeFinding.passed(
                DISTANCE_FROM_MODEL, MODEL_DISTANCE, "Distance from model 10.00 → 0.00 pp"));
  }

  @Test
  void theCashBufferIsTheTargetForCash_soKeepingItIsNoDistance() {
    var input =
        holding(Map.of(FUND_A, "570000", FUND_B, "380000"), "50000")
            .cashBuffer(new BigDecimal("50000"))
            .build();

    var outcome = check(input, SIXTY_FORTY, List.of());

    assertThat(outcome.distance().payload())
        .isEqualTo(Map.of("beforePercentagePoints", "0.00", "afterPercentagePoints", "0.00"));
  }

  @Test
  void
      aLiquiditySaleThatGrowsTheDistance_warnsWithItsReasons_theFundsOutsideTolerance_andTheDeadline() {
    var input = holding(Map.of(FUND_A, "600000", FUND_B, "350000"), "50000").build();
    var orders = List.of(etf(TransactionType.SELL, FUND_B, "100000").build());

    var outcome =
        ModelDistanceCheck.check(
            ProjectedPortfolio.of(input, orders),
            new ModelDistanceCheck.Context(
                SIXTY_FORTY,
                ZERO,
                result(
                    input,
                    SELL,
                    List.of(
                        new TradeCalculation(
                            FUND_A, ZERO, new BigDecimal("0.60"), HARD_LIMIT_CAPPED))),
                orders,
                Set.of(FUND_C),
                List.of(FUND_B),
                new BigDecimal("0.05"),
                "12 days to the sisekord 4 p 2.6.1 deadline 2026-12-20"));

    assertThat(outcome.findings())
        .containsExactly(
            PreTradeFinding.warning(
                DISTANCE_FROM_MODEL,
                MODEL_DISTANCE,
                null,
                "Distance from model grows 5.00 → 15.00 pp: liquidity sale; cut at a hard limit:"
                    + " IE00000000A1; left out: IE00000000C3; no units the fund may sell:"
                    + " IE00000000B2. outside the 5.00 pp tolerance after the trades:"
                    + " IE00000000B2 25.00% (model 40.00%). 12 days to the sisekord 4 p 2.6.1"
                    + " deadline 2026-12-20"));
  }

  @Test
  void aGrowingDistanceWithNoKnownReason_warnsWithTheDistanceAlone_notNamingABreachLeftAsACut() {
    var input = holding(Map.of(FUND_A, "600000", FUND_B, "400000"), "0").build();
    var orders = List.of(etf(TransactionType.SELL, FUND_B, "10000").build());

    var outcome =
        ModelDistanceCheck.check(
            ProjectedPortfolio.of(input, orders),
            new ModelDistanceCheck.Context(
                SIXTY_FORTY,
                ZERO,
                result(
                    input,
                    REBALANCE,
                    List.of(
                        new TradeCalculation(
                            FUND_A, ZERO, new BigDecimal("0.60"), HARD_LIMIT_EXCEEDED))),
                orders,
                Set.of(),
                List.of(),
                null,
                null));

    assertThat(outcome.findings())
        .containsExactly(
            PreTradeFinding.warning(
                DISTANCE_FROM_MODEL,
                MODEL_DISTANCE,
                null,
                "Distance from model grows 0.00 → 1.00 pp"));
  }

  private static ModelDistanceCheck.Outcome check(
      FundTransactionInput input, List<ModelWeight> weights, List<TransactionOrder> orders) {
    return ModelDistanceCheck.check(
        ProjectedPortfolio.of(input, orders),
        new ModelDistanceCheck.Context(
            weights,
            input.cashBuffer(),
            result(input, REBALANCE, List.of(new TradeCalculation(FUND_A, ZERO, ZERO, OK))),
            orders,
            Set.of(),
            List.of(),
            null,
            null));
  }

  private static FundCalculationResult result(
      FundTransactionInput input, TransactionMode mode, List<TradeCalculation> trades) {
    return new FundCalculationResult(TUK75, mode, input, trades, ZERO, null, List.of());
  }
}
