package ee.tuleva.onboarding.investment.transaction.export;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record DraftDay(
    LocalDate tradeDate,
    FileStamp stamp,
    List<TransactionOrder> orders,
    Map<ExportFile, byte[]> brokerFiles) {

  public DraftDay {
    orders = List.copyOf(orders);
    brokerFiles = Map.copyOf(brokerFiles);
  }

  static DraftDay of(OrderDay day) {
    return new DraftDay(day.tradeDate(), day.dayPackage().stamp(), day.orders(), day.brokerFiles());
  }
}
