package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.groupingBy;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class UnexecutedPendingTrades {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final Set<OrderStatus> SENT_TO_THE_MARKET = EnumSet.of(SENT, EXECUTED);

  private final SebTradeListLookup tradeListLookup;
  private final SebPendingTransactionExtractor extractor;
  private final SebClientNameToFundResolver fundResolver;
  private final TransactionOrderRepository orderRepository;
  private final TransactionExecutionRepository executionRepository;

  Map<String, BigDecimal> quantitiesByIsin(TulevaFund fund, LocalDate asOfDate) {
    Optional<InvestmentReport> report = tradeListLookup.describing(asOfDate);
    if (report.isEmpty()) {
      log.info(
          "No SEB pending report as of the reconciled date, no pending trade explains a"
              + " difference: fundCode={}, asOfDate={}",
          fund.getCode(),
          asOfDate);
      return Map.of();
    }
    Map<String, BigDecimal> quantities = new TreeMap<>();
    extractor.extractWithDiagnostics(report.get()).rows().stream()
        .flatMap(
            row ->
                PendingTrade.of(row, asOfDate, fundResolver.resolve(row.clientName()).orElse(null))
                    .stream())
        .collect(groupingBy(PendingTrade::clientRef))
        .forEach(
            (clientRef, listed) ->
                orderRepository
                    .findByOrderUuid(clientRef)
                    .filter(order -> isSentOrderOf(order, fund))
                    .ifPresent(order -> addNotYetRecorded(order, listed, quantities)));
    return quantities;
  }

  private static boolean isSentOrderOf(TransactionOrder order, TulevaFund fund) {
    return order.getFund() == fund && SENT_TO_THE_MARKET.contains(order.getOrderStatus());
  }

  private void addNotYetRecorded(
      TransactionOrder order, List<PendingTrade> listed, Map<String, BigDecimal> quantities) {
    BigDecimal listedQuantity =
        listed.stream()
            .filter(trade -> trade.isOf(order))
            .map(PendingTrade::quantity)
            .reduce(ZERO, BigDecimal::add);
    if (listedQuantity.signum() == 0) {
      return;
    }
    BigDecimal notYetRecorded = listedQuantity.subtract(recordedQuantity(order));
    if (notYetRecorded.signum() > 0) {
      quantities.merge(
          order.getInstrumentIsin(),
          order.getTransactionType() == SELL ? notYetRecorded.negate() : notYetRecorded,
          BigDecimal::add);
    }
  }

  private BigDecimal recordedQuantity(TransactionOrder order) {
    return executionRepository.findAllByOrderId(order.getId()).stream()
        .map(TransactionExecution::getExecutedQuantity)
        .filter(Objects::nonNull)
        .map(BigDecimal::abs)
        .reduce(ZERO, BigDecimal::add);
  }

  private record PendingTrade(
      UUID clientRef,
      String isin,
      TransactionType side,
      BigDecimal quantity,
      @Nullable TulevaFund namedFund) {

    static Optional<PendingTrade> of(
        SebPendingTransactionRow row, LocalDate asOfDate, @Nullable TulevaFund namedFund) {
      UUID clientRef = row.clientRef();
      String isin = row.isin();
      TransactionType side = row.side();
      BigDecimal quantity = row.quantity();
      Instant tradedAt = row.tradeDate();
      if (clientRef == null
          || isin == null
          || side == null
          || quantity == null
          || tradedAt == null
          || LocalDate.ofInstant(tradedAt, TALLINN).isAfter(asOfDate)) {
        return Optional.empty();
      }
      return Optional.of(new PendingTrade(clientRef, isin, side, quantity.abs(), namedFund));
    }

    boolean isOf(TransactionOrder order) {
      return isin.equals(order.getInstrumentIsin())
          && side == order.getTransactionType()
          && (namedFund == null || namedFund == order.getFund());
    }
  }
}
