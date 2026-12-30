package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.SETTLEMENT_TIMING;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.REBALANCE_GAP;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.RoundingMode.FLOOR;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class DraftSettlementTiming {

  private final SettlementTimingWarningService settlementTimingWarningService;
  private final TransactionOrderRepository orderRepository;

  List<PreTradeFinding> check(
      TulevaFund fund, List<TransactionOrder> orders, Optional<BigDecimal> cashAfterTrades) {
    return settlementTimingWarningService
        .warningsForOrders(
            fund,
            isinsOf(orders, FUND, SELL),
            isinsOf(orders, ETF, SELL),
            isinsOf(orders, ETF, BUY))
        .stream()
        .map(
            warning ->
                warning.type() == PEVA_DEADLINE_MISS
                    ? lateSales(warning, orders, cashAfterTrades)
                    : rebalanceGap(warning))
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

  private PreTradeFinding lateSales(
      SettlementTimingWarning warning,
      List<TransactionOrder> orders,
      Optional<BigDecimal> cashAfterTrades) {
    String timing =
        "Sales settle on %s, after the PEVA/RAVA execution on %s"
            .formatted(warning.sellSettlementDate(), warning.deadlineDate());
    return cashAfterTrades
        .flatMap(cash -> withoutLateProceeds(cash, warning, orders))
        .map(cash -> lateSales(timing, cash))
        .orElseGet(
            () ->
                PreTradeFinding.error(
                    SETTLEMENT_TIMING, PreTradeFindingKind.PEVA_DEADLINE_MISS, timing));
  }

  private static PreTradeFinding lateSales(String timing, BigDecimal cashWithoutThem) {
    String text =
        "%s: without their proceeds the cash after the trades is EUR %s"
            .formatted(timing, cashWithoutThem.setScale(2, FLOOR).toPlainString());
    return cashWithoutThem.signum() < 0
        ? PreTradeFinding.error(SETTLEMENT_TIMING, PreTradeFindingKind.PEVA_DEADLINE_MISS, text)
        : PreTradeFinding.warning(SETTLEMENT_TIMING, PreTradeFindingKind.PEVA_DEADLINE_MISS, text);
  }

  private Optional<BigDecimal> withoutLateProceeds(
      BigDecimal cashAfterTrades, SettlementTimingWarning warning, List<TransactionOrder> orders) {
    LocalDate execution = warning.deadlineDate();
    Set<String> lateIsins =
        settlementTimingWarningService.salesSettlingAfter(
            execution, isinsOf(orders, FUND, SELL), isinsOf(orders, ETF, SELL));
    List<Optional<BigDecimal>> lateProceeds =
        Stream.concat(
                orders.stream().filter(order -> lateIsins.contains(order.getInstrumentIsin())),
                orderRepository.findUnsettledOrders(warning.fund(), execution).stream()
                    .filter(order -> settlesAfter(order, execution)))
            .filter(order -> order.getTransactionType() == SELL)
            .map(order -> Optional.ofNullable(order.getOrderAmount()))
            .toList();
    return lateProceeds.stream().allMatch(Optional::isPresent)
        ? Optional.of(
            lateProceeds.stream()
                .flatMap(Optional::stream)
                .reduce(cashAfterTrades, BigDecimal::subtract))
        : Optional.empty();
  }

  private static boolean settlesAfter(TransactionOrder order, LocalDate date) {
    LocalDate settlement = order.getExpectedSettlementDate();
    return settlement != null && settlement.isAfter(date);
  }

  private static PreTradeFinding rebalanceGap(SettlementTimingWarning warning) {
    return PreTradeFinding.warning(
        SETTLEMENT_TIMING,
        REBALANCE_GAP,
        "Index-fund sales settle on %s, after the ETF purchases on %s"
            .formatted(warning.sellSettlementDate(), warning.deadlineDate()));
  }
}
