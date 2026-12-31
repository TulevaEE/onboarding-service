package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.position.SecurityQuantities;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@NullMarked
class FundFillBookingReader {

  private final FundPositionRepository fundPositionRepository;
  private final OpenTradeSource openTradeSource;
  private final UnsettledTradeReader unsettledTradeReader;
  private final TransactionOrderRepository orderRepository;
  private final TransactionExecutionRepository executionRepository;

  FundFillBookings read(TulevaFund fund, LocalDate positionDate, LocalDate asOfDate) {
    OpenOrderFills open = openOrderFills(fund, positionDate, asOfDate);
    List<FundFill> fills =
        FundFill.reportedOn(positionDate, open.orders(), open.executions()).toList();
    if (fills.isEmpty()) {
      return FundFillBookings.none();
    }
    Optional<LocalDate> previousReportDate =
        fundPositionRepository.findLatestNavDateByFundAndAsOfDate(fund, positionDate.minusDays(1));
    Optional<List<FundPosition>> previousHoldings =
        previousReportDate.map(date -> holdings(fund, date));
    List<FundPosition> holdings = holdings(fund, positionDate);
    FundFillBookings bookings =
        new FundFillBookings(
            CashBookingAttribution.of(
                fund,
                fills,
                openTradeSource.openTrades(positionDate),
                unsettledTradeReader.read(fund, positionDate)),
            UnitBookingAttribution.of(
                fills,
                Stream.of(
                        previousReportDate
                            .map(from -> isinsOfOtherFills(fund, from, positionDate, fills))
                            .orElse(Set.of()),
                        previousHoldings
                            .map(SecurityQuantities::isinsWithoutQuantity)
                            .orElse(Set.of()),
                        SecurityQuantities.isinsWithoutQuantity(holdings))
                    .flatMap(Set::stream)
                    .collect(toSet()),
                previousHoldings.map(SecurityQuantities::byIsin),
                SecurityQuantities.byIsin(holdings)));
    log.info(
        "Fund fills reported on the position date, booked in the SEB report: fund={},"
            + " positionDate={}, cash={}, units={}",
        fund,
        positionDate,
        bookings.cashByExecution(),
        bookings.unitsByExecution());
    return bookings;
  }

  private record OpenOrderFills(
      List<TransactionOrder> orders, Map<Long, List<TransactionExecution>> executions) {}

  private OpenOrderFills openOrderFills(
      TulevaFund fund, LocalDate positionDate, LocalDate asOfDate) {
    List<TransactionOrder> orders =
        List.copyOf(
            Stream.of(
                    orderRepository.findSalesTheReportMayNotShowYet(fund, positionDate, asOfDate),
                    orderRepository.findStillListedWithAFillReportedOn(fund, positionDate),
                    orderRepository.findUnsettledOrders(fund, asOfDate))
                .flatMap(List::stream)
                .filter(order -> order.getId() != null)
                .collect(
                    toMap(
                        TransactionOrder::getId,
                        identity(),
                        (first, second) -> first,
                        LinkedHashMap::new))
                .values());
    if (orders.isEmpty()) {
      return new OpenOrderFills(List.of(), Map.of());
    }
    return new OpenOrderFills(
        orders,
        executionRepository
            .findByOrderIdIn(orders.stream().map(TransactionOrder::getId).toList())
            .stream()
            .filter(execution -> Objects.nonNull(execution.getOrderId()))
            .collect(groupingBy(TransactionExecution::getOrderId)));
  }

  private Set<String> isinsOfOtherFills(
      TulevaFund fund, LocalDate previousReportDate, LocalDate positionDate, List<FundFill> fills) {
    return executionRepository.findIsinsOfOtherFillsTheReportsMayBookBetween(
        fund.name(),
        previousReportDate,
        positionDate,
        fills.stream().map(FundFill::executionId).toList());
  }

  private List<FundPosition> holdings(TulevaFund fund, LocalDate date) {
    return fundPositionRepository.findByNavDateAndFundAndAccountType(date, fund, SECURITY);
  }
}
