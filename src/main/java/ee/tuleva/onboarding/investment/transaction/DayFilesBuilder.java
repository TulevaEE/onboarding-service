package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingBatch;
import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingOrder;
import ee.tuleva.onboarding.investment.transaction.export.BrokerFileGenerator;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DayFilesBuilder {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);

  private final TransactionOrderRepository orderRepository;
  private final SettlementDateCalculator settlementDateCalculator;
  private final BrokerFileGenerator brokerFileGenerator;
  private final ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  private final TransactionOrderFactory orderFactory;

  DayFiles build(List<TransactionBatch> batches, Instant sentAt) {
    LocalDate tradeDate = sentAt.atZone(TALLINN).toLocalDate();
    List<SendingBatch> sendingBatches =
        batches.stream().map(batch -> sendingBatch(batch, sentAt)).toList();
    InstrumentNames theDaysNames =
        batches.stream()
            .map(batch -> instrumentNamesOf(batch.getFund(), tradeDate))
            .reduce(InstrumentNames.NONE, InstrumentNames::orElse);
    List<TransactionOrder> theDaysOrdersAsSent =
        sendingBatches.stream()
            .map(sending -> sending.ordersAsSentAt(sentAt))
            .flatMap(List::stream)
            .toList();
    Map<ExportFile, byte[]> brokerFiles =
        brokerFileGenerator.generate(
            theDaysOrdersAsSent,
            theDaysNames.labels(),
            theDaysNames.rics(),
            theDaysNames.bbgTickers(),
            tradeDate);
    return new DayFiles(sendingBatches, brokerFiles);
  }

  private SendingBatch sendingBatch(TransactionBatch batch, Instant sentAt) {
    List<TransactionOrder> orders = orderRepository.findByBatchId(batch.getId());
    orderFactory.requireQuantitiesForNonAmountOrders(batch, orders);
    return new SendingBatch(
        batch, orders.stream().map(order -> sendingOrder(order, sentAt)).toList());
  }

  private SendingOrder sendingOrder(TransactionOrder order, Instant sentAt) {
    return new SendingOrder(
        order,
        settlementDateCalculator.calculateSettlementDate(
            sentAt, order.getInstrumentType(), order.getInstrumentIsin()));
  }

  private InstrumentNames instrumentNamesOf(TulevaFund fund, LocalDate tradeDate) {
    List<ModelPortfolioAllocation> currentAllocations =
        modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, tradeDate);
    List<ModelPortfolioAllocation> previousAllocations =
        modelPortfolioAllocationRepository.findPreviousByFundAsOf(fund, tradeDate);
    var mergedAllocations = new ArrayList<>(previousAllocations);
    mergedAllocations.addAll(currentAllocations);
    return new InstrumentNames(
        lookupMap(mergedAllocations, ModelPortfolioAllocation::getLabel),
        lookupMap(mergedAllocations, ModelPortfolioAllocation::getTicker),
        lookupMap(mergedAllocations, ModelPortfolioAllocation::getBbgTicker));
  }

  private static Map<String, String> lookupMap(
      List<ModelPortfolioAllocation> allocations,
      Function<ModelPortfolioAllocation, @Nullable String> valueExtractor) {
    return allocations.stream()
        .filter(
            allocation -> allocation.getIsin() != null && valueExtractor.apply(allocation) != null)
        .collect(toMap(ModelPortfolioAllocation::getIsin, valueExtractor, (a, b) -> b));
  }

  private record InstrumentNames(
      Map<String, String> labels, Map<String, String> rics, Map<String, String> bbgTickers) {

    static final InstrumentNames NONE = new InstrumentNames(Map.of(), Map.of(), Map.of());

    InstrumentNames orElse(InstrumentNames other) {
      return new InstrumentNames(
          firstWins(labels, other.labels),
          firstWins(rics, other.rics),
          firstWins(bbgTickers, other.bbgTickers));
    }

    private static Map<String, String> firstWins(
        Map<String, String> first, Map<String, String> second) {
      Map<String, String> merged = new LinkedHashMap<>(second);
      merged.putAll(first);
      return Map.copyOf(merged);
    }
  }
}
