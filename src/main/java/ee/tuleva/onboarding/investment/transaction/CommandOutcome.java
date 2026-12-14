package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

sealed interface CommandOutcome
    permits ProcessCommandResult,
        CommandOutcome.StoppedByInputGates,
        CommandOutcome.NoTrades,
        CommandOutcome.Failed,
        CommandOutcome.ProcessingThrew {

  default List<TransactionOrder> orders() {
    return List.of();
  }

  default List<GateFailure> gateFailures() {
    return List.of();
  }

  record StoppedByInputGates(TulevaFund fund, LocalDate asOfDate, List<InputGateFailure> failures)
      implements CommandOutcome {

    @Override
    public List<GateFailure> gateFailures() {
      return failures.stream().map(GateFailure::of).toList();
    }

    List<Map<String, Object>> gateFailurePayloads() {
      return gateFailures().stream().map(GateFailure::toPayload).toList();
    }
  }

  record NoTrades(ModeSuggestion suggestion) implements CommandOutcome {}

  record Failed() implements CommandOutcome {}

  record ProcessingThrew() implements CommandOutcome {}
}
