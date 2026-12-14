package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingBatch;
import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingOrder;
import ee.tuleva.onboarding.investment.transaction.InstrumentNamesLookup.InstrumentNames;
import ee.tuleva.onboarding.investment.transaction.export.BrokerFileGenerator;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DayFilesBuilder {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);

  private final TransactionOrderRepository orderRepository;
  private final SettlementDateCalculator settlementDateCalculator;
  private final BrokerFileGenerator brokerFileGenerator;
  private final InstrumentNamesLookup instrumentNamesLookup;
  private final TransactionOrderFactory orderFactory;

  DayFiles build(List<TransactionBatch> batches, Instant sentAt) {
    LocalDate tradeDate = sentAt.atZone(TALLINN).toLocalDate();
    List<SendingBatch> sendingBatches =
        batches.stream().map(batch -> sendingBatch(batch, sentAt)).toList();
    List<TransactionOrder> theDaysOrdersAsSent =
        sendingBatches.stream()
            .map(sending -> sending.ordersAsSentAt(sentAt))
            .flatMap(List::stream)
            .toList();
    InstrumentNames theDaysNames =
        instrumentNamesLookup.theDaysNames(
            batches,
            theDaysOrdersAsSent.stream().map(TransactionOrder::getInstrumentIsin).toList(),
            tradeDate);
    Map<ExportFile, byte[]> brokerFiles =
        brokerFileGenerator.generate(
            theDaysOrdersAsSent,
            theDaysNames.displayNames(),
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
}
