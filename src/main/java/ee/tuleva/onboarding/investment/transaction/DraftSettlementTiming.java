package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.SETTLEMENT_TIMING;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.REBALANCE_GAP;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class DraftSettlementTiming {

  private final SettlementTimingWarningService settlementTimingWarningService;

  List<PreTradeFinding> check(TulevaFund fund, List<TransactionOrder> orders) {
    return settlementTimingWarningService
        .warningsForOrders(
            fund,
            isinsOf(orders, FUND, SELL),
            isinsOf(orders, ETF, SELL),
            isinsOf(orders, ETF, BUY))
        .stream()
        .map(DraftSettlementTiming::finding)
        .toList();
  }

  private static List<String> isinsOf(
      List<TransactionOrder> orders, InstrumentType instrumentType, TransactionType side) {
    return orders.stream()
        .filter(order -> order.getInstrumentType() == instrumentType)
        .filter(order -> order.getTransactionType() == side)
        .map(TransactionOrder::getInstrumentIsin)
        .distinct()
        .sorted()
        .toList();
  }

  private static PreTradeFinding finding(SettlementTimingWarning warning) {
    return warning.type() == PEVA_DEADLINE_MISS
        ? PreTradeFinding.error(
            SETTLEMENT_TIMING,
            PreTradeFindingKind.PEVA_DEADLINE_MISS,
            null,
            "Sales settle on %s, after the PEVA/RAVA execution on %s"
                .formatted(warning.sellSettlementDate(), warning.deadlineDate()))
        : PreTradeFinding.warning(
            SETTLEMENT_TIMING,
            REBALANCE_GAP,
            null,
            "Index-fund sales settle on %s, after the ETF purchases on %s"
                .formatted(warning.sellSettlementDate(), warning.deadlineDate()));
  }
}
