package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record CreateTransactionCommandRequest(
    @NotNull TulevaFund fund,
    @Nullable TransactionMode mode,
    @NotNull LocalDate asOfDate,
    @Nullable Map<String, Object> manualAdjustments,
    @Nullable @Valid CashOverride cash,
    @Nullable Set<@NotNull @Pattern(regexp = "[A-Z]{2}[A-Z0-9]{9}[0-9]") String> excludeIsins,
    @Nullable List<@NotNull @Valid PriceOverride> prices,
    @Nullable @Valid AcceptedHoldingDifferences acceptedHoldingDifferences,
    @Nullable PriceDateRule priceDateRule,
    @Nullable List<@NotNull @Valid PriceDeviationConfirmation> confirmedPriceDeviations,
    @Nullable List<@NotNull @Valid VenueOverride> venueOverrides) {

  static CreateTransactionCommandRequest withOnlyCash(
      TulevaFund fund,
      @Nullable TransactionMode mode,
      LocalDate asOfDate,
      @Nullable CashOverride cash) {
    return new CreateTransactionCommandRequest(
        fund, mode, asOfDate, null, cash, null, null, null, null, null, null);
  }
}
