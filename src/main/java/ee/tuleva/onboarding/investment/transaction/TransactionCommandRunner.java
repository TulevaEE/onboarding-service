package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import ee.tuleva.onboarding.investment.transaction.TradePrepSummaryNotifier.PreparedFund;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Component
@RequiredArgsConstructor
@NullMarked
class TransactionCommandRunner {

  private final TransactionCommandRepository commandRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final TransactionPreparationService preparationService;
  private final TradePrepInputGateNotifier inputGateNotifier;
  private final TradePrepSummaryNotifier summaryNotifier;
  private final EntityManager entityManager;
  private final Clock clock;

  TransactionCommandResponse createAndProcess(
      CreateTransactionCommandRequest request, Actor actor) {
    return createAndProcessEach(List.of(request), actor).getFirst();
  }

  List<TransactionCommandResponse> createAndProcessAll(
      @Nullable List<TulevaFund> funds,
      @Nullable TransactionMode mode,
      LocalDate asOfDate,
      Actor actor,
      Map<TulevaFund, CashOverride> cashOverrides) {
    List<TulevaFund> targetFunds =
        funds == null || funds.isEmpty() ? List.of(TulevaFund.values()) : funds;
    if (!targetFunds.containsAll(cashOverrides.keySet())) {
      throw new ResponseStatusException(
          BAD_REQUEST,
          "Cash override for fund not in batch: funds="
              + targetFunds
              + ", cashFunds="
              + cashOverrides.keySet());
    }
    return createAndProcessEach(
        targetFunds.stream()
            .map(
                fund ->
                    CreateTransactionCommandRequest.withOnlyCash(
                        fund, mode, asOfDate, cashOverrides.get(fund)))
            .toList(),
        actor);
  }

  private List<TransactionCommandResponse> createAndProcessEach(
      List<CreateTransactionCommandRequest> requests, Actor actor) {
    List<PreparedFund> prepared = new ArrayList<>();
    try {
      return requests.stream()
          .map(request -> createAndProcessOne(request, actor, prepared))
          .toList();
    } finally {
      inputGateNotifier.notifyStopped(PreparedFund.stopsAmong(prepared), actor);
      summaryNotifier.notifyReady(prepared, actor);
    }
  }

  private TransactionCommandResponse createAndProcessOne(
      CreateTransactionCommandRequest request, Actor actor, List<PreparedFund> prepared) {
    forgetEntitiesAnEarlierCommandOfThisRequestLoaded();
    TransactionCommand command = TransactionCommand.requested(request, actor.recordedAs());
    commandRepository.save(command);
    log.info(
        "Admin transaction command created: id={}, fund={}, mode={}, asOfDate={}",
        command.getId(),
        command.getFund(),
        command.getMode(),
        command.getAsOfDate());
    CommandOutcome outcome = processedOrSummarisedAsFailed(command, prepared);
    prepared.add(new PreparedFund(command, outcome));
    return TransactionCommandResponse.from(
        command, outcome.orders(), outcome.gateFailures(), snapshotOf(command));
  }

  private CommandOutcome processedOrSummarisedAsFailed(
      TransactionCommand command, List<PreparedFund> prepared) {
    TransactionCommand.BeforeTheRun before = command.beforeTheRun();
    try {
      return preparationService.processCommand(command);
    } catch (RuntimeException e) {
      prepared.add(new PreparedFund(command, new CommandOutcome.Failed()));
      command.failWithoutTheRolledBackRun(before, e.getMessage(), Instant.now(clock));
      commandRepository.save(command);
      throw e;
    }
  }

  private void forgetEntitiesAnEarlierCommandOfThisRequestLoaded() {
    entityManager.clear();
  }

  @Nullable
  private Map<String, Object> snapshotOf(TransactionCommand command) {
    return TransactionAuditEvent.snapshotOf(command, auditEventRepository);
  }
}
