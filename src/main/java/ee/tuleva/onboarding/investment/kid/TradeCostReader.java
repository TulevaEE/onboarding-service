package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.KidCalendar.ESTONIAN_ZONE;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static java.math.BigDecimal.ZERO;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TradeCostReader {

  private final TransactionOrderRepository orderRepository;
  private final TransactionExecutionRepository executionRepository;
  private final RegistryCompleteness registryCompleteness;
  private final ArrivalPrices arrivalPrices;

  TradeCosts read(TulevaFund fund, LocalDate from, LocalDate to) {
    Map<Long, TransactionOrder> ordersById =
        orderRepository.findByFund(fund).stream()
            .collect(toMap(TransactionOrder::getId, identity()));
    if (ordersById.isEmpty()) {
      return new TradeCosts(List.of());
    }
    var executions = executionRepository.findByOrderIdIn(ordersById.keySet());
    var periodEnds = startOf(to.plusDays(1));
    var trades = new ArrayList<TradeCost>();
    var refusals =
        new ArrayList<>(registryCompleteness.gapsBefore(periodEnds, ordersById, executions));
    executionsBetween(executions, startOf(from), periodEnds)
        .forEach(
            execution -> costOrRefuse(orderOf(ordersById, execution), execution, trades, refusals));
    if (!refusals.isEmpty()) {
      throw new KidCalculationRefusedException(String.join("; ", refusals));
    }
    return new TradeCosts(trades);
  }

  private static Instant startOf(LocalDate day) {
    return day.atStartOfDay(ESTONIAN_ZONE).toInstant();
  }

  private static List<TransactionExecution> executionsBetween(
      List<TransactionExecution> executions, Instant periodStarts, Instant periodEnds) {
    return executions.stream()
        .filter(
            execution -> {
              var executedAt = execution.getExecutionTimestamp();
              return executedAt != null
                  && !executedAt.isBefore(periodStarts)
                  && executedAt.isBefore(periodEnds);
            })
        .sorted(
            comparing(
                    (TransactionExecution execution) -> required(execution.getExecutionTimestamp()))
                .thenComparing(TransactionExecution::getId))
        .toList();
  }

  private static TransactionOrder orderOf(
      Map<Long, TransactionOrder> ordersById, TransactionExecution execution) {
    return requireNonNull(
        ordersById.get(execution.getOrderId()),
        () ->
            "Execution of an order outside the fund: executionId=%d, orderId=%d"
                .formatted(execution.getId(), execution.getOrderId()));
  }

  private static Optional<String> whyTheFillCannotBeCosted(
      TransactionOrder order, TransactionExecution execution) {
    var quantity = execution.getExecutedQuantity();
    var price = execution.getUnitPrice();
    if (quantity == null || price == null || quantity.signum() <= 0 || price.signum() <= 0) {
      return Optional.of(
          "Trade without its fill: executionId=%d, isin=%s, quantity=%s, price=%s"
              .formatted(execution.getId(), order.getInstrumentIsin(), quantity, price));
    }
    if (order.getInstrumentType() == ETF && order.getOrderType() != MOC) {
      return Optional.of(
          ("ETF trade not at the close, its arrival price (the mid when sent, Annex VI p 14) is"
                  + " not recorded: executionId=%d, isin=%s, tradeDate=%s, orderType=%s")
              .formatted(
                  execution.getId(),
                  order.getInstrumentIsin(),
                  tradeDate(execution),
                  order.getOrderType()));
    }
    if (order.getInstrumentType() == FUND && execution.getNavDate() == null) {
      return Optional.of(
          ("Fund trade without the pricing date of its trade confirmation, the trade date's NAV"
                  + " is not its dealing price: executionId=%d, isin=%s, tradeDate=%s")
              .formatted(execution.getId(), order.getInstrumentIsin(), tradeDate(execution)));
    }
    return Optional.empty();
  }

  private void costOrRefuse(
      TransactionOrder order,
      TransactionExecution execution,
      List<TradeCost> trades,
      List<String> refusals) {
    var unusableFill = whyTheFillCannotBeCosted(order, execution);
    if (unusableFill.isPresent()) {
      refusals.add(unusableFill.get());
      return;
    }
    var priceDate = arrivalPriceDate(order, execution);
    var arrivalPrice =
        arrivalPrices.on(order.getInstrumentIsin(), order.getInstrumentType(), priceDate);
    if (arrivalPrice.isEmpty()) {
      refusals.add(noArrivalPrice(order, execution, priceDate));
      return;
    }
    trades.add(tradeCost(order, execution, priceDate, arrivalPrice.get()));
  }

  private static String noArrivalPrice(
      TransactionOrder order, TransactionExecution execution, LocalDate priceDate) {
    return ("No arrival price, an ETF's being the close of its exchange and a fund's the NAV of"
            + " its pricing date: executionId=%d, isin=%s, instrumentType=%s, priceDate=%s")
        .formatted(
            execution.getId(), order.getInstrumentIsin(), order.getInstrumentType(), priceDate);
  }

  private static TradeCost tradeCost(
      TransactionOrder order,
      TransactionExecution execution,
      LocalDate arrivalPriceDate,
      BigDecimal arrivalPrice) {
    return new TradeCost(
        execution.getId(),
        tradeDate(execution),
        order.getInstrumentIsin(),
        order.getInstrumentType(),
        order.getTransactionType(),
        required(execution.getExecutedQuantity()),
        required(execution.getUnitPrice()),
        arrivalPriceDate,
        arrivalPrice,
        feesRecordedInTheRegistry(execution));
  }

  private static LocalDate arrivalPriceDate(
      TransactionOrder order, TransactionExecution execution) {
    return order.getInstrumentType() == ETF
        ? tradeDate(execution)
        : required(execution.getNavDate());
  }

  private static LocalDate tradeDate(TransactionExecution execution) {
    return LocalDate.ofInstant(required(execution.getExecutionTimestamp()), ESTONIAN_ZONE);
  }

  private static BigDecimal feesRecordedInTheRegistry(TransactionExecution execution) {
    return orZero(execution.getCommissionAmount()).add(orZero(execution.getSettlementFeeAmount()));
  }

  private static BigDecimal orZero(@Nullable BigDecimal fee) {
    return fee == null ? ZERO : fee;
  }

  private static <T> T required(@Nullable T value) {
    return requireNonNull(value, "A fill field checked before costing the trade");
  }
}
