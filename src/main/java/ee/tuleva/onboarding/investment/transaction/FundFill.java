package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.util.Objects.requireNonNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
record FundFill(
    long executionId,
    String isin,
    TransactionType side,
    @Nullable BigDecimal units,
    @Nullable BigDecimal cash,
    @Nullable String reference) {

  static Stream<FundFill> reportedOn(
      LocalDate positionDate,
      List<TransactionOrder> orders,
      Map<Long, List<TransactionExecution>> executionsByOrder) {
    return orders.stream()
        .flatMap(
            order ->
                executionsByOrder.getOrDefault(order.getId(), List.of()).stream()
                    .filter(
                        execution ->
                            execution.getId() != null
                                && InPositionReport.isAFundFillTheReportMayBookOnlyTheNextDay(
                                    order, execution, positionDate))
                    .map(execution -> of(order, execution)));
  }

  static FundFill of(TransactionOrder order, TransactionExecution execution) {
    return new FundFill(
        requireNonNull(execution.getId(), "Fund fill without an id: orderId=" + order.getId()),
        order.getInstrumentIsin(),
        order.getTransactionType(),
        absOf(execution.getExecutedQuantity()),
        absOf(execution.getTotalConsideration()),
        execution.getBrokerTransactionId());
  }

  private static @Nullable BigDecimal absOf(@Nullable BigDecimal amount) {
    return amount == null ? null : amount.abs();
  }

  boolean unitsAreKnown() {
    return units != null;
  }

  BigDecimal unitChange() {
    BigDecimal known = requireNonNull(units, "Fund fill without units: executionId=" + executionId);
    return side == SELL ? known.negate() : known;
  }
}
