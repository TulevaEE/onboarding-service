package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record TransactionCommandResponse(
    Long id,
    TulevaFund fund,
    @Nullable TransactionMode mode,
    LocalDate asOfDate,
    CommandStatus status,
    @Nullable String errorMessage,
    List<GateFailure> inputGateFailures,
    @Nullable Long batchId,
    @Nullable BigDecimal cash,
    @Nullable String cashComment,
    List<String> excludeIsins,
    List<PriceOverride> prices,
    @Nullable AcceptedHoldingDifferences acceptedHoldingDifferences,
    PriceDateRule priceDateRule,
    List<PriceDeviationConfirmation> confirmedPriceDeviations,
    List<VenueOverride> venueOverrides,
    List<TransactionOrderResponse> orders,
    @Nullable Map<String, Object> calculationSnapshot,
    @Nullable SuggestedMode suggestedMode) {

  static TransactionCommandResponse from(
      TransactionCommand command,
      List<TransactionOrder> orders,
      List<GateFailure> inputGateFailures,
      @Nullable Map<String, Object> calculationSnapshot) {
    return new TransactionCommandResponse(
        command.getId(),
        command.getFund(),
        command.getMode(),
        command.getAsOfDate(),
        command.getStatus(),
        command.getErrorMessage(),
        inputGateFailures,
        command.getBatchId(),
        command.getCash(),
        command.getCashComment(),
        command.sortedExcludeIsins(),
        command.getPrices(),
        acceptedInIsinOrder(command),
        command.getPriceDateRule(),
        command.sortedConfirmedPriceDeviations(),
        command.sortedVenueOverrides(),
        orders.stream().map(TransactionOrderResponse::from).toList(),
        calculationSnapshot,
        command.getSuggestedMode());
  }

  @Nullable
  private static AcceptedHoldingDifferences acceptedInIsinOrder(TransactionCommand command) {
    AcceptedHoldingDifferences accepted = command.getAcceptedHoldingDifferences();
    return accepted == null ? null : accepted.inIsinOrder();
  }
}
