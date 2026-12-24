package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SETTLED;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

import ee.tuleva.onboarding.investment.transaction.OrderFills;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RegistryCompleteness {

  private static final Set<OrderStatus> SENT_TO_THE_MARKET = Set.of(SENT, EXECUTED, SETTLED);

  private final OrderFills orderFills;

  List<String> gapsBefore(
      Instant periodEnds,
      Map<Long, TransactionOrder> ordersById,
      List<TransactionExecution> fills) {
    return Stream.concat(
            ordersWithoutTheirFullFill(periodEnds, ordersById, fills),
            fillsWithoutTheirExecutionTime(periodEnds, ordersById, fills))
        .toList();
  }

  private Stream<String> ordersWithoutTheirFullFill(
      Instant periodEnds,
      Map<Long, TransactionOrder> ordersById,
      List<TransactionExecution> fills) {
    Map<Long, List<TransactionExecution>> fillsByOrderId =
        fills.stream().collect(groupingBy(TransactionExecution::getOrderId));
    return ordersById.values().stream()
        .filter(order -> SENT_TO_THE_MARKET.contains(order.getOrderStatus()))
        .filter(order -> mayHaveTradedBefore(order, periodEnds))
        .filter(
            order -> isNotFullyFilled(order, fillsByOrderId.getOrDefault(order.getId(), List.of())))
        .sorted(comparing(TransactionOrder::getId))
        .map(
            order ->
                ("Order sent without its full fill in the registry: orderId=%d, isin=%s,"
                        + " sentAt=%s, fillsRecorded=%d")
                    .formatted(
                        order.getId(),
                        order.getInstrumentIsin(),
                        order.getOrderTimestamp(),
                        fillsByOrderId.getOrDefault(order.getId(), List.of()).size()));
  }

  private boolean isNotFullyFilled(TransactionOrder order, List<TransactionExecution> fills) {
    return fills.isEmpty() || orderFills.isShortFilled(order, fills);
  }

  private static Stream<String> fillsWithoutTheirExecutionTime(
      Instant periodEnds,
      Map<Long, TransactionOrder> ordersById,
      List<TransactionExecution> fills) {
    return fills.stream()
        .filter(fill -> fill.getExecutionTimestamp() == null)
        .filter(
            fill ->
                mayHaveTradedBefore(
                    requireNonNull(
                        ordersById.get(fill.getOrderId()),
                        () ->
                            "Fill of an order outside the fund: executionId=%d, orderId=%d"
                                .formatted(fill.getId(), fill.getOrderId())),
                    periodEnds))
        .sorted(comparing(TransactionExecution::getId))
        .map(
            fill ->
                "Fill without its execution time: executionId=%d, orderId=%d"
                    .formatted(fill.getId(), fill.getOrderId()));
  }

  private static boolean mayHaveTradedBefore(TransactionOrder order, Instant periodEnds) {
    var sentAt = order.getOrderTimestamp();
    return sentAt == null || sentAt.isBefore(periodEnds);
  }
}
