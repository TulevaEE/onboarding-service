package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.TransactionBatch.AS_OF_DATE;
import static org.springframework.transaction.annotation.Isolation.REPEATABLE_READ;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.transaction.calculation.TradeCalculationEngine;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionPreparationService {

  private final TransactionInputService inputService;
  private final TradeCalculationEngine calculationEngine;
  private final TransactionBatchRepository batchRepository;
  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final TransactionCommandRepository commandRepository;
  private final TransactionOrderFactory orderFactory;
  private final SettlementTimingWarningService settlementTimingWarningService;
  private final TradePrepInputGates inputGates;
  private final CalculationInputReader calculationInputReader;
  private final PreTradeChecks preTradeChecks;
  private final ModeSuggester modeSuggester;
  private final Clock clock;

  @Transactional(isolation = REPEATABLE_READ)
  public CommandOutcome processCommand(TransactionCommand command) {
    @Nullable FundTransactionInput input = null;
    @Nullable TransactionBatch batch = null;
    try {
      log.info(
          "Processing command: id={}, fund={}, mode={}",
          command.getId(),
          command.getFund(),
          command.getMode());

      Instant calculationStartedAt = Instant.now(clock);
      GateCheck gates = inputGates.verify(command);
      input = gatherInput(command, gates);
      FundTransactionInput modelInput = input;
      var choice = modeSuggester.choose(command, modelInput);
      if (choice.needsNoTrades()) {
        return noTrades(command, modelInput, choice);
      }
      input =
          VenueOverrides.appliedTo(modelInput, command.getVenueOverrides())
              .excluding(command.getExcludeIsins());

      var inputReports =
          calculationInputReader.read(
              command.getFund(), command.getAsOfDate(), input.positionDate());
      var result = calculationEngine.calculate(input, choice.modeToCalculate());

      TransactionBatch draft =
          TransactionBatch.builder()
              .fund(command.getFund())
              .status(BatchStatus.DRAFT)
              .createdBy(actorOf(command))
              .createdAt(calculationStartedAt)
              .metadata(
                  Map.of(
                      "commandId",
                      command.getId(),
                      "mode",
                      choice.modeToCalculate().name(),
                      AS_OF_DATE,
                      command.getAsOfDate().toString(),
                      CalculationInputs.KEY,
                      inputReports.payload()))
              .build();
      var calculated =
          orderFactory.createOrders(
              draft, result, command.getAsOfDate(), Instant.now(clock), gates.pricing());
      batchRepository.save(draft);
      batch = draft;
      orderRepository.saveAll(calculated.orders());

      auditEventRepository.save(
          TransactionAuditEvent.builder()
              .batch(batch)
              .eventType("CALCULATION_COMPLETED")
              .actor(actorOf(command))
              .createdAt(Instant.now(clock))
              .payload(
                  TransactionCommandPayloads.completed(
                      command,
                      gates,
                      input,
                      inputReports,
                      result,
                      calculated,
                      preTradeChecks.onTheDraft(
                          new PreTradeDraft(command, modelInput, input, result, calculated, draft)),
                      TransactionAuditPayloads.serializeSettlementWarnings(
                          settlementTimingWarningService.activeWarnings(command.getFund())),
                      choice.suggestionPayload()))
              .build());

      command.setMode(choice.modeToCalculate());
      command.setStatus(CommandStatus.CALCULATED);
      command.setBatchId(batch.getId());
      command.setProcessedAt(Instant.now(clock));
      commandRepository.save(command);

      log.info(
          "Command processed: id={}, batchId={}, orderCount={}",
          command.getId(),
          batch.getId(),
          calculated.orders().size());

      return new ProcessCommandResult(batch, calculated.orders());

    } catch (RuntimeException e) {
      CommandOutcome outcome = loggedOutcomeOf(command, e);
      markFailed(command, input, batch, e, e.getMessage());
      return outcome;
    }
  }

  void recordFailedRun(TransactionCommand command, RuntimeException e) {
    String reasonTheRunRecorded = command.getErrorMessage();
    try {
      markFailed(
          command,
          null,
          null,
          e,
          reasonTheRunRecorded != null ? reasonTheRunRecorded : e.getMessage());
    } catch (RuntimeException notRecorded) {
      e.addSuppressed(notRecorded);
      log.error("Failed run could not be recorded: id={}", command.getId(), notRecorded);
    }
  }

  private CommandOutcome noTrades(
      TransactionCommand command, FundTransactionInput input, ModeSuggester.ModeChoice choice) {
    command.setStatus(CommandStatus.CALCULATED);
    command.setProcessedAt(Instant.now(clock));
    commandRepository.save(command);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .eventType(TransactionAuditEvent.NO_TRADES_SUGGESTED)
            .dedupKey(String.valueOf(command.getId()))
            .actor(actorOf(command))
            .createdAt(Instant.now(clock))
            .payload(choice.noTradesPayload(command, input))
            .build());
    log.info(
        "Command needs no trades: id={}, fund={}, suggestedMode={}",
        command.getId(),
        command.getFund(),
        command.getSuggestedMode());
    return choice.noTrades();
  }

  private static CommandOutcome loggedOutcomeOf(TransactionCommand command, RuntimeException e) {
    if (e instanceof TradePrepInputGateException stopped) {
      log.warn("Command stopped by input gates: id={}, reason={}", command.getId(), e.getMessage());
      return stopped.stop();
    }
    log.error("Command processing failed: id={}", command.getId(), e);
    return new CommandOutcome.Failed();
  }

  private void markFailed(
      TransactionCommand command,
      @Nullable FundTransactionInput input,
      @Nullable TransactionBatch batch,
      RuntimeException e,
      @Nullable String reason) {
    command.setStatus(CommandStatus.FAILED);
    command.setErrorMessage(reason);
    command.setProcessedAt(Instant.now(clock));
    commandRepository.save(command);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("CALCULATION_FAILED")
            .dedupKey(String.valueOf(command.getId()))
            .actor(actorOf(command))
            .createdAt(Instant.now(clock))
            .payload(TransactionCommandPayloads.failed(command, input, e))
            .build());
  }

  private FundTransactionInput gatherInput(TransactionCommand command, GateCheck gates) {
    return command
        .cashWithItsSource()
        .map(
            cash ->
                inputService.gatherInput(
                    command.getFund(),
                    command.getAsOfDate(),
                    command.getManualAdjustments(),
                    cash,
                    gates.pricing()))
        .orElseGet(
            () ->
                inputService.gatherInput(
                    command.getFund(),
                    command.getAsOfDate(),
                    command.getManualAdjustments(),
                    gates.pricing()));
  }

  private static String actorOf(TransactionCommand command) {
    return command.getActor() == null ? "system" : command.getActor();
  }
}
