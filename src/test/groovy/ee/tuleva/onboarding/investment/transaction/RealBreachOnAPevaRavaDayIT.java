package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.AMUNDI_ETF;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.TRADE_DAY_AN_INDEX_FUND_SALE_MISSES_THE_EXECUTION;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.WORLD_FUND;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.XTRACKERS_ETF;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL_FAST;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.investment.check.limit.HardPositionBreaches;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({
  PevaRavaDayFixture.Stack.class,
  BreachMarks.class,
  RebalanceDeadlines.class,
  HardPositionBreaches.class,
  BatchConfirmations.class,
  TwoConfirmationsRule.class,
  AdminTokenAuthenticator.class,
  RealBreachOnAPevaRavaDayIT.Operators.class
})
class RealBreachOnAPevaRavaDayIT {

  private static final LocalDate TRADE_DAY = TRADE_DAY_AN_INDEX_FUND_SALE_MISSES_THE_EXECUTION;
  private static final String PREPARER = "operator-1";

  @TestConfiguration
  static class Operators {

    @Bean
    AdminTokenProperties adminTokenProperties() {
      return new AdminTokenProperties("shared-token", "ops-token", Map.of(PREPARER, "token-1"));
    }

    @Bean
    OrderSendAccess orderSendAccess() {
      return operator -> Optional.empty();
    }
  }

  @Autowired PevaRavaDayFixture pevaRavaDay;
  @Autowired PreTradeCheckGate gate;
  @Autowired BreachMarks marks;
  @Autowired TransactionOrderRepository orderRepository;

  @BeforeEach
  void setUp() {
    pevaRavaDay.atTenInTheMorningOf(TRADE_DAY);
    pevaRavaDay.givenTheModelAndItsLimits();
    pevaRavaDay.givenAPevaPayoutOf("2000000");
    pevaRavaDay.givenTheWorldFundOverItsThirtyPercentHardLimit("600000");
  }

  @Test
  void theSellFastThatCoversThePayoutFirst_isConfirmableOnlyOnceTheRealBreachIsMarked() {
    TransactionCommand sellFast = pevaRavaDay.calculated(TRADE_DAY, SELL_FAST);
    TransactionBatch batch = pevaRavaDay.batchOf(sellFast);

    assertThat(sellFast.getSuggestedMode()).isEqualTo(SuggestedMode.REBALANCE);
    assertThat(orderRepository.findByBatchId(batch.getId()))
        .extracting(TransactionOrder::getTransactionType, TransactionOrder::getInstrumentIsin)
        .containsExactlyInAnyOrder(tuple(SELL, AMUNDI_ETF), tuple(SELL, XTRACKERS_ETF));
    assertThatThrownBy(() -> gate.requireConfirmable(batch))
        .isInstanceOf(TransactionBatchRefusedException.class);

    marks.markReal(
        batch.getId(),
        new MarkRealBreachRequest(
            WORLD_FUND, "The PEVA payout is covered first", LocalDate.of(2026, 12, 31)),
        PREPARER);

    assertThat(gate.requireConfirmable(batch))
        .extracting(PreTradeFinding::kind, PreTradeFinding::severity, PreTradeFinding::isin)
        .containsExactly(tuple(POSITION_LIMIT, WARNING, WORLD_FUND));
  }
}
