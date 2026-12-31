package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.InputGateFailure.HoldingMismatch;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoRegistryHoldings;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoReportSecurities;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.RegisterNotRefreshed;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

sealed interface CommandOutcome
    permits ProcessCommandResult,
        CommandOutcome.StoppedByInputGates,
        CommandOutcome.NoTrades,
        CommandOutcome.Failed {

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

    StoppedByInputGates noting(CostBasisRefresh registerRefresh) {
      return registerRefresh
          .staleLedgerNote()
          .filter(note -> comparedTheRegister())
          .map(
              note ->
                  new StoppedByInputGates(
                      fund,
                      asOfDate,
                      Stream.concat(failures.stream(), Stream.of(new RegisterNotRefreshed(note)))
                          .toList()))
          .orElse(this);
    }

    private boolean comparedTheRegister() {
      return failures.stream()
          .anyMatch(
              failure ->
                  failure instanceof HoldingMismatch
                      || failure instanceof NoRegistryHoldings
                      || failure instanceof NoReportSecurities);
    }

    List<Map<String, Object>> gateFailurePayloads() {
      return gateFailures().stream().map(GateFailure::toPayload).toList();
    }
  }

  record NoTrades(ModeSuggestion suggestion) implements CommandOutcome {}

  record Failed() implements CommandOutcome {}
}
