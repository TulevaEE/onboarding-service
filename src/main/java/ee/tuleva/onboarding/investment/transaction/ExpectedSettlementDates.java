package ee.tuleva.onboarding.investment.transaction;

import java.time.LocalDate;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record ExpectedSettlementDates(Map<Long, LocalDate> correctedByExecutionId) {

  public static ExpectedSettlementDates uncorrected() {
    return new ExpectedSettlementDates(Map.of());
  }

  public @Nullable LocalDate of(TransactionExecution execution) {
    Long id = execution.getId();
    LocalDate corrected = id == null ? null : correctedByExecutionId.get(id);
    return corrected != null ? corrected : execution.getScheduledSettlementDate();
  }
}
