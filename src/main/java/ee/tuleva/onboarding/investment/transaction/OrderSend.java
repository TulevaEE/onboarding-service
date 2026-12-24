package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
record OrderSend(
    LocalDate tradeDate,
    Instant filesMadeAt,
    int packageNumber,
    @Nullable String confirmedFingerprint,
    OrderSender sender,
    List<Long> batchIds,
    @Nullable DashboardPackage dashboard,
    Instant createdAt) {

  OrderSend {
    batchIds = List.copyOf(batchIds);
  }

  FileStamp stamp() {
    return new FileStamp(filesMadeAt, packageNumber);
  }
}
