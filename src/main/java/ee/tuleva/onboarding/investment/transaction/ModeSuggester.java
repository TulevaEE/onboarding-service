package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;

import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindow;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindows;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class ModeSuggester {

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final BigDecimal SHORTFALL_THE_ENGINE_SELLS_FOR = new BigDecimal("-0.01");

  private final RebalanceWindows rebalanceWindows;
  private final SettlementTimingWarningService settlementTimingWarningService;

  ModeSuggestion suggest(FundTransactionInput input, LocalDate asOfDate) {
    BigDecimal freeCash = input.freeCash();
    boolean belowZero = freeCash.compareTo(SHORTFALL_THE_ENGINE_SELLS_FOR) < 0;
    if (belowZero) {
      Optional<SettlementTimingWarning> deadlineMiss = slowSaleMissesThePayout(input);
      if (deadlineMiss.isPresent()) {
        return new ModeSuggestion(
            SuggestedMode.SELL_FAST,
            "Free cash %s is below zero, and an index fund sale placed today settles on %s,"
                    .formatted(EuroText.of(freeCash), date(deadlineMiss.get().sellSettlementDate()))
                + " after the PEVA/RAVA execution on "
                + date(deadlineMiss.get().deadlineDate()));
      }
    }
    Optional<RebalanceWindow> rebalance = openRebalanceWithoutOrders(input, asOfDate);
    if (rebalance.isPresent()) {
      return new ModeSuggestion(
          SuggestedMode.REBALANCE,
          "The model portfolio of %s is not rebalanced yet and no Rebalance orders were sent:"
                  .formatted(date(rebalance.get().modelEffectiveDate()))
              + " deadline "
              + date(rebalance.get().deadline()));
    }
    if (belowZero) {
      return new ModeSuggestion(
          SuggestedMode.SELL, "Free cash %s is below zero".formatted(EuroText.of(freeCash)));
    }
    BigDecimal minimum = input.minTransactionThreshold();
    if (freeCash.compareTo(minimum) >= 0) {
      return new ModeSuggestion(
          SuggestedMode.BUY,
          "Free cash %s is at least the minimum transaction %s"
              .formatted(EuroText.of(freeCash), EuroText.of(minimum)));
    }
    return new ModeSuggestion(
        SuggestedMode.NO_TRADES,
        "Free cash %s is below the minimum transaction %s"
            .formatted(EuroText.of(freeCash), EuroText.of(minimum)));
  }

  private Optional<SettlementTimingWarning> slowSaleMissesThePayout(FundTransactionInput input) {
    return settlementTimingWarningService.activeWarnings(input.fund()).stream()
        .filter(warning -> warning.type() == PEVA_DEADLINE_MISS)
        .findFirst();
  }

  private Optional<RebalanceWindow> openRebalanceWithoutOrders(
      FundTransactionInput input, LocalDate asOfDate) {
    return rebalanceWindows
        .current(input.fund(), asOfDate)
        .filter(window -> !window.closed())
        .filter(window -> window.sentRebalanceOrders().isEmpty());
  }

  private static String date(LocalDate date) {
    return date.format(DATE);
  }
}
