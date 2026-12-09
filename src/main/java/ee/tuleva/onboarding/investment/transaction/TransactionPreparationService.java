package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.TransactionBatch.AS_OF_DATE;
import static java.util.Objects.requireNonNull;
import static org.springframework.transaction.annotation.Isolation.REPEATABLE_READ;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.transaction.calculation.TradeCalculationEngine;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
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
      input = gatherInput(command, gates.pricing());
      FundTransactionInput modelInput = input;
      @Nullable ModeSuggestion suggestion = suggestionFor(command, modelInput);
      TransactionMode mode = command.getMode();
      if (mode == null) {
        ModeSuggestion suggested = requireNonNull(suggestion);
        Optional<TransactionMode> suggestedMode = suggested.mode().mode();
        if (suggestedMode.isEmpty()) {
          return noTrades(command, modelInput, suggested);
        }
        mode = suggestedMode.get();
      }
      input =
          VenueOverrides.appliedTo(modelInput, command.getVenueOverrides())
              .excluding(command.getExcludeIsins());

      var inputReports =
          calculationInputReader.read(
              command.getFund(), command.getAsOfDate(), input.positionDate());
      var result = calculationEngine.calculate(input, mode);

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
                      mode.name(),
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
                      suggestion))
              .build());

      command.setMode(mode);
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
      markFailed(command, input, batch, e);
      return outcome;
    }
  }

  private @Nullable ModeSuggestion suggestionFor(
      TransactionCommand command, FundTransactionInput input) {
    try {
      ModeSuggestion suggestion = modeSuggester.suggest(input, command.getAsOfDate());
      command.setSuggestedMode(suggestion.mode());
      return suggestion;
    } catch (RuntimeException e) {
      if (command.getMode() == null) {
        throw e;
      }
      log.warn(
          "Mode suggestion failed, calculating the chosen mode: id={}, mode={}",
          command.getId(),
          command.getMode(),
          e);
      return null;
    }
  }

  private CommandOutcome noTrades(
      TransactionCommand command, FundTransactionInput input, ModeSuggestion suggestion) {
    command.setStatus(CommandStatus.CALCULATED);
    command.setProcessedAt(Instant.now(clock));
    commandRepository.save(command);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .eventType(TransactionAuditEvent.NO_TRADES_SUGGESTED)
            .dedupKey(String.valueOf(command.getId()))
            .actor(actorOf(command))
            .createdAt(Instant.now(clock))
            .payload(TransactionCommandPayloads.noTrades(command, input, suggestion))
            .build());
    log.info(
        "Command needs no trades: id={}, fund={}, reason={}",
        command.getId(),
        command.getFund(),
        suggestion.reason());
    return new CommandOutcome.NoTrades(suggestion);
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
      RuntimeException e) {
    command.setStatus(CommandStatus.FAILED);
    command.setErrorMessage(e.getMessage());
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

  private FundTransactionInput gatherInput(TransactionCommand command, TradePrepPricing pricing) {
    BigDecimal cash = command.getCash();
    if (cash == null) {
      return inputService.gatherInput(
          command.getFund(), command.getAsOfDate(), command.getManualAdjustments(), pricing);
    }
    String comment = command.getCashComment();
    if (comment == null || comment.isBlank()) {
      throw new IllegalStateException(
          "A cash figure needs a comment saying where it comes from: commandId=" + command.getId());
    }
    return inputService.gatherInput(
        command.getFund(), command.getAsOfDate(), command.getManualAdjustments(), cash, pricing);
  }

  private static String actorOf(TransactionCommand command) {
    return command.getActor() == null ? "system" : command.getActor();
  }
}
