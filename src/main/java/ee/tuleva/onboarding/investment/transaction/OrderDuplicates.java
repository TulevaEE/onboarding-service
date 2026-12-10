package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.CONFIRMED;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DRAFT;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SETTLED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DUPLICATES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ANOTHER_OPEN_BATCH;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ORDER_ALREADY_SENT;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class OrderDuplicates {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final List<BatchStatus> OPEN = List.of(DRAFT, CONFIRMED);
  private static final List<OrderStatus> ALREADY_SENT = List.of(SENT, EXECUTED, SETTLED);
  private static final Comparator<TransactionBatch> BY_CALCULATION_START =
      Comparator.comparing(TransactionBatch::getCreatedAt).thenComparing(TransactionBatch::getId);

  private final TransactionBatchRepository batchRepository;
  private final TransactionOrderRepository orderRepository;
  private final Clock clock;

  List<PreTradeFinding> of(TransactionBatch batch, List<TransactionOrder> orders) {
    LocalDate today = LocalDate.now(clock.withZone(TALLINN));
    Instant from = today.atStartOfDay(TALLINN).toInstant();
    Instant until = today.plusDays(1).atStartOfDay(TALLINN).toInstant();
    List<TransactionOrder> sentToday =
        orderRepository
            .findByFundAndOrderStatusInAndOrderTimestampGreaterThanEqualAndOrderTimestampLessThan(
                batch.getFund(), ALREADY_SENT, from, until);
    return Stream.concat(
            otherOpenBatches(batch, from, until),
            orders.stream()
                .sorted(Comparator.comparing(TransactionOrder::getInstrumentIsin))
                .filter(order -> sentToday.stream().anyMatch(sent -> identical(order, sent)))
                .map(OrderDuplicates::alreadySent))
        .toList();
  }

  private Stream<PreTradeFinding> otherOpenBatches(
      TransactionBatch batch, Instant from, Instant until) {
    return batchRepository
        .findByFundAndStatusInAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            batch.getFund(), OPEN, from, until)
        .stream()
        .filter(other -> !Objects.equals(other.getId(), batch.getId()))
        .filter(other -> other.getStatus() == CONFIRMED || calculatedLater(other, batch))
        .sorted(Comparator.comparing(TransactionBatch::getId))
        .map(OrderDuplicates::anotherOpenBatch);
  }

  private static boolean calculatedLater(TransactionBatch other, TransactionBatch batch) {
    return BY_CALCULATION_START.compare(other, batch) > 0;
  }

  private static PreTradeFinding anotherOpenBatch(TransactionBatch other) {
    return PreTradeFinding.error(
        DUPLICATES,
        ANOTHER_OPEN_BATCH,
        other.getStatus() == CONFIRMED
            ? "Batch %s of %s was confirmed today and is not sent yet"
                .formatted(other.getId(), other.getFund())
            : "Batch %s of %s is a later calculation from today: this draft is superseded, confirm that one"
                .formatted(other.getId(), other.getFund()));
  }

  private static boolean identical(TransactionOrder order, TransactionOrder sent) {
    return order.getInstrumentIsin().equals(sent.getInstrumentIsin())
        && order.getTransactionType() == sent.getTransactionType()
        && sameSize(order, sent);
  }

  private static boolean sameSize(TransactionOrder order, TransactionOrder sent) {
    return order.getOrderQuantity() != null || sent.getOrderQuantity() != null
        ? same(order.getOrderQuantity(), sent.getOrderQuantity())
        : same(order.getOrderAmount(), sent.getOrderAmount());
  }

  private static boolean same(@Nullable BigDecimal one, @Nullable BigDecimal other) {
    return one != null && other != null && one.compareTo(other) == 0;
  }

  private static PreTradeFinding alreadySent(TransactionOrder order) {
    return PreTradeFinding.error(
        DUPLICATES,
        ORDER_ALREADY_SENT,
        order.getInstrumentIsin(),
        "%s %s of this size was already sent today"
            .formatted(order.getTransactionType(), order.getInstrumentIsin()));
  }
}
