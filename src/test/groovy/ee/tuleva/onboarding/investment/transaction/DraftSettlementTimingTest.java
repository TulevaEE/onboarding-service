package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.SETTLEMENT_TIMING;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_B;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_C;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DraftSettlementTimingTest {

  private static final LocalDate EXECUTION = LocalDate.of(2027, 1, 4);
  private static final LocalDate AFTER_THE_EXECUTION = LocalDate.of(2027, 1, 5);
  private static final List<TransactionOrder> ORDERS =
      List.of(
          etf(SELL, FUND_A, "40000").instrumentType(FUND).build(),
          etf(SELL, FUND_C, "25000").build(),
          etf(BUY, FUND_B, "65000").build());

  @Mock private SettlementTimingWarningService settlementTimingWarningService;
  @Mock private TransactionOrderRepository orderRepository;

  private DraftSettlementTiming settlementTiming;

  @BeforeEach
  void setUp() {
    settlementTiming = new DraftSettlementTiming(settlementTimingWarningService, orderRepository);
    given(
            settlementTimingWarningService.warningsForOrders(
                TUK75, List.of(FUND_A), List.of(FUND_C), List.of(FUND_B)))
        .willReturn(
            List.of(
                new SettlementTimingWarning(
                    PEVA_DEADLINE_MISS, TUK75, AFTER_THE_EXECUTION, EXECUTION, "logged")));
  }

  @ParameterizedTest
  @CsvSource({"40000.01, WARNING", "40000, WARNING", "39999.99, ERROR"})
  void aLateSaleIsAWarning_onlyWhileTheCashWithoutItsProceedsIsNotBelowZero(
      BigDecimal cashAfterTrades, PreTradeSeverity expected) {
    givenOnlyTheIndexFundSaleSettlesLate();

    assertThat(settlementTiming.check(TUK75, ORDERS, Optional.of(cashAfterTrades)))
        .extracting(PreTradeFinding::check, PreTradeFinding::kind, PreTradeFinding::severity)
        .containsExactly(
            tuple(SETTLEMENT_TIMING, PreTradeFindingKind.PEVA_DEADLINE_MISS, expected));
  }

  @Test
  void theProceedsOfASaleAlreadySentThatSettlesLate_doNotCoverThePayoutEither() {
    givenOnlyTheIndexFundSaleSettlesLate();
    given(orderRepository.findUnsettledOrders(TUK75, EXECUTION))
        .willReturn(
            List.of(
                sent(SELL, "10000", AFTER_THE_EXECUTION),
                sent(SELL, "7000", EXECUTION),
                sent(BUY, "3000", AFTER_THE_EXECUTION)));

    assertThat(severityWithCash("50000")).isEqualTo(WARNING);
    assertThat(severityWithCash("49999.99")).isEqualTo(ERROR);
  }

  @Test
  void aSentLateSaleWithoutAnAmount_leavesTheErrorInPlace() {
    givenOnlyTheIndexFundSaleSettlesLate();
    given(orderRepository.findUnsettledOrders(TUK75, EXECUTION))
        .willReturn(
            List.of(
                etf(SELL, FUND_B, "1")
                    .orderAmount(null)
                    .orderStatus(SENT)
                    .expectedSettlementDate(AFTER_THE_EXECUTION)
                    .build()));

    assertThat(severityWithCash("1000000")).isEqualTo(ERROR);
  }

  @Test
  void aLateSaleWithoutARecordedCashAfterTheTrades_staysAnError() {
    assertThat(settlementTiming.check(TUK75, ORDERS, Optional.empty()))
        .extracting(PreTradeFinding::severity)
        .containsExactly(ERROR);
  }

  private PreTradeSeverity severityWithCash(String cash) {
    return settlementTiming
        .check(TUK75, ORDERS, Optional.of(new BigDecimal(cash)))
        .getFirst()
        .severity();
  }

  private void givenOnlyTheIndexFundSaleSettlesLate() {
    given(
            settlementTimingWarningService.salesSettlingAfter(
                EXECUTION, List.of(FUND_A), List.of(FUND_C)))
        .willReturn(Set.of(FUND_A));
  }

  private static TransactionOrder sent(TransactionType side, String amount, LocalDate settlement) {
    return etf(side, FUND_B, amount).orderStatus(SENT).expectedSettlementDate(settlement).build();
  }
}
