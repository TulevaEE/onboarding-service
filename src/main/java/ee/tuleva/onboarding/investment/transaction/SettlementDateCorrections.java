package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.ACTUAL_SETTLEMENT_DATE;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.EXPECTED_SETTLEMENT_DATE;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@NullMarked
public class SettlementDateCorrections {

  private final RegisterCorrectionRepository corrections;

  @Transactional(readOnly = true)
  public ExpectedSettlementDates expectedSettlementDatesOf(
      Collection<TransactionExecution> executions) {
    if (executions.isEmpty()) {
      return ExpectedSettlementDates.uncorrected();
    }
    Map<Long, RegisterCorrection> latest =
        corrections
            .findByKindAndExecutionIds(
                EXPECTED_SETTLEMENT_DATE,
                executions.stream().map(TransactionExecution::getId).toList())
            .stream()
            .collect(
                toMap(
                    correction -> requireNonNull(correction.executionId()),
                    identity(),
                    (earlier, later) -> later));
    return new ExpectedSettlementDates(
        latest.entrySet().stream()
            .collect(toMap(Map.Entry::getKey, entry -> correctedDateOf(entry.getValue()))));
  }

  @Transactional(readOnly = true)
  public @Nullable LocalDate expectedSettlementDateOf(TransactionExecution execution) {
    return corrections
        .findLatestByKindAndExecutionId(EXPECTED_SETTLEMENT_DATE, execution.getId())
        .map(SettlementDateCorrections::correctedDateOf)
        .orElse(execution.getScheduledSettlementDate());
  }

  @Transactional(readOnly = true)
  public LocalDate actualSettlementDateOf(TransactionSettlement settlement) {
    return corrections
        .findLatestByKindAndOrderId(ACTUAL_SETTLEMENT_DATE, settlement.getOrderId())
        .map(SettlementDateCorrections::correctedDateOf)
        .orElse(settlement.getReportDate());
  }

  private static LocalDate correctedDateOf(RegisterCorrection correction) {
    return requireNonNull(
        correction.correctedDate(),
        "Settlement date correction without a date: correctionId=" + correction.id());
  }
}
