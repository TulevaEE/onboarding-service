package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.TransactionBatch.AS_OF_DATE;

import ee.tuleva.onboarding.investment.transaction.calculation.TradeCalculationEngine;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DraftBatchCalculator {

  private final CalculationInputReader calculationInputReader;
  private final TradeCalculationEngine calculationEngine;
  private final TransactionOrderFactory orderFactory;
  private final Clock clock;

  PreTradeDraft calculate(
      TransactionCommand command,
      FundTransactionInput modelInput,
      FundTransactionInput input,
      TransactionMode mode,
      TradePrepPricing pricing,
      Instant calculationStartedAt) {
    CalculationInputs inputReports =
        calculationInputReader.read(command.getFund(), command.getAsOfDate(), input.positionDate());
    FundCalculationResult result = calculationEngine.calculate(input, mode);
    TransactionBatch batch =
        TransactionBatch.builder()
            .fund(command.getFund())
            .status(BatchStatus.DRAFT)
            .createdBy(command.actorOrSystem())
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
    CalculatedOrders calculated =
        orderFactory.createOrders(
            batch, result, command.getAsOfDate(), Instant.now(clock), pricing);
    return new PreTradeDraft(command, modelInput, input, inputReports, result, calculated, batch);
  }
}
