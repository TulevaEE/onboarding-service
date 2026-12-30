package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.AMUNDI_ETF;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.EMERGING_FUND;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.POSITION_DATE;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.TRADE_DAY_AN_INDEX_FUND_SALE_MISSES_THE_EXECUTION;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.WORLD_FUND;
import static ee.tuleva.onboarding.investment.transaction.PevaRavaDayFixture.XTRACKERS_ETF;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(PevaRavaDayFixture.Stack.class)
class LateRebalanceSaleOnAPevaRavaDayIT {

  private static final LocalDate TRADE_DAY = TRADE_DAY_AN_INDEX_FUND_SALE_MISSES_THE_EXECUTION;

  @Autowired PevaRavaDayFixture pevaRavaDay;
  @Autowired PreTradeCheckGate gate;
  @Autowired TransactionOrderRepository orderRepository;

  @BeforeEach
  void setUp() {
    pevaRavaDay.atTenInTheMorningOf(TRADE_DAY);
    pevaRavaDay.givenTheModelAndItsLimits();
    pevaRavaDay.givenAPevaPayoutOf("2000000");
  }

  @Test
  void aLateIndexFundSaleThePayoutDoesNotNeed_isConfirmableWithAWarning() {
    givenHoldingsWithCash("7600000");

    TransactionBatch batch = rebalanceSellingTheWorldFund();

    assertThat(gate.recordedFor(batch))
        .filteredOn(finding -> finding.kind() == PEVA_DEADLINE_MISS)
        .extracting(PreTradeFinding::severity)
        .containsExactly(WARNING);
    assertThatCode(() -> gate.requireConfirmable(batch)).doesNotThrowAnyException();
  }

  @Test
  void aLateIndexFundSaleThePayoutNeeds_isRefused() {
    givenHoldingsWithCash("5000000");

    TransactionBatch batch = rebalanceSellingTheWorldFund();

    assertThat(gate.recordedFor(batch))
        .filteredOn(finding -> finding.kind() == PEVA_DEADLINE_MISS)
        .extracting(PreTradeFinding::severity)
        .containsExactly(ERROR);
    assertThatThrownBy(() -> gate.requireConfirmable(batch))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  private TransactionBatch rebalanceSellingTheWorldFund() {
    TransactionBatch batch = pevaRavaDay.batchOf(pevaRavaDay.calculated(TRADE_DAY, REBALANCE));
    assertThat(orderRepository.findByBatchId(batch.getId()))
        .filteredOn(order -> order.getTransactionType() == SELL)
        .extracting(TransactionOrder::getInstrumentIsin)
        .containsExactly(WORLD_FUND);
    return batch;
  }

  private void givenHoldingsWithCash(String cash) {
    pevaRavaDay.givenPosition(POSITION_DATE, CASH, "Cash account", null, cash);
    pevaRavaDay.givenPosition(POSITION_DATE, SECURITY, "World fund", WORLD_FUND, "31000000");
    pevaRavaDay.givenPosition(POSITION_DATE, SECURITY, "Amundi ETF", AMUNDI_ETF, "28500000");
    pevaRavaDay.givenPosition(POSITION_DATE, SECURITY, "Xtrackers ETF", XTRACKERS_ETF, "28500000");
    pevaRavaDay.givenPosition(POSITION_DATE, SECURITY, "Emerging fund", EMERGING_FUND, "11400000");
  }
}
