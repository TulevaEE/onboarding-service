package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.HARD;
import static ee.tuleva.onboarding.investment.check.limit.LimitSeverity.positionSeverity;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.transaction.ModelDistanceCheck.percent;
import static ee.tuleva.onboarding.investment.transaction.SuggestedMode.BUY;
import static ee.tuleva.onboarding.investment.transaction.SuggestedMode.NO_TRADES;
import static ee.tuleva.onboarding.investment.transaction.SuggestedMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.SuggestedMode.SELL;
import static ee.tuleva.onboarding.investment.transaction.SuggestedMode.SELL_FAST;
import static ee.tuleva.onboarding.investment.transaction.TransactionAuditPayloads.putIfPresent;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.investment.check.limit.LimitSeverity.Reading;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindow;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindows;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@NullMarked
class ModeSuggester {

  record ModeChoice(@Nullable ModeSuggestion suggestion, @Nullable TransactionMode mode) {

    boolean needsNoTrades() {
      return mode == null;
    }

    TransactionMode modeToCalculate() {
      return requireNonNull(mode);
    }

    Map<String, Object> noTradesPayload(TransactionCommand command, FundTransactionInput input) {
      ModeSuggestion noTrades = requireNonNull(suggestion);
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put(
          "input", TransactionInputPayloads.serializeInput(input, command.getManualAdjustments()));
      putIfPresent(payload, "cashComment", command.getCashComment());
      payload.put(ModeSuggestion.PAYLOAD_KEY, noTrades.payload());
      payload.put(
          "summary",
          Map.of(
              "fund", command.getFund().name(),
              "suggestedMode", noTrades.mode().name(),
              "tradeCount", 0,
              "noTradeReason", noTrades.reason()));
      return payload;
    }

    @Nullable Map<String, Object> suggestionPayload() {
      return suggestion == null ? null : suggestion.payload();
    }

    CommandOutcome noTrades() {
      if (!needsNoTrades()) {
        throw new IllegalStateException("A mode was chosen, trades are calculated: mode=" + mode);
      }
      return new CommandOutcome.NoTrades(requireNonNull(suggestion));
    }
  }

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final BigDecimal SHORTFALL_THE_ENGINE_SELLS_FOR = new BigDecimal("-0.01");

  private final RebalanceWindows rebalanceWindows;
  private final SettlementTimingWarningService settlementTimingWarningService;
  private final Clock clock;

  ModeChoice choose(TransactionCommand command, FundTransactionInput input) {
    TransactionMode chosen = command.getMode();
    try {
      ModeSuggestion suggestion = suggest(input, command.getAsOfDate());
      command.setSuggestedMode(suggestion.mode());
      return new ModeChoice(
          suggestion, chosen == null ? suggestion.mode().mode().orElse(null) : chosen);
    } catch (RuntimeException e) {
      if (chosen == null || e instanceof DataAccessException) {
        throw e;
      }
      log.warn(
          "Mode suggestion failed, calculating the chosen mode: id={}, mode={}",
          command.getId(),
          chosen,
          e);
      return new ModeChoice(null, chosen);
    }
  }

  ModeSuggestion suggest(FundTransactionInput input, LocalDate asOfDate) {
    return rebalanceDue(input, asOfDate)
        .map(rebalance -> withAShortfall(rebalance, input, asOfDate))
        .orElseGet(() -> byTheCash(input, asOfDate));
  }

  private Optional<ModeSuggestion> rebalanceDue(FundTransactionInput input, LocalDate asOfDate) {
    List<String> reasons =
        Stream.of(hardLimitBreaches(input), modelRebalanceDue(input, asOfDate))
            .flatMap(Optional::stream)
            .toList();
    return reasons.isEmpty()
        ? Optional.empty()
        : Optional.of(new ModeSuggestion(REBALANCE, String.join("; ", reasons)));
  }

  private ModeSuggestion withAShortfall(
      ModeSuggestion rebalance, FundTransactionInput input, LocalDate asOfDate) {
    BigDecimal freeCash = input.freeCash();
    if (!isAShortfall(freeCash)) {
      return rebalance;
    }
    return rebalance.alongside(
        slowSaleMissesThePayout(input, asOfDate)
            .map(
                deadlineMiss ->
                    shortfallMissingThePayout(freeCash, deadlineMiss)
                        + ": Sell (fast) covers the payout first, Rebalance does not choose sales"
                        + " by when they settle")
            .orElseGet(
                () ->
                    "Free cash %s is below zero, Rebalance sells for it too"
                        .formatted(EuroText.of(freeCash))));
  }

  private ModeSuggestion byTheCash(FundTransactionInput input, LocalDate asOfDate) {
    BigDecimal freeCash = input.freeCash();
    if (!isAShortfall(freeCash)) {
      return byTheCashToInvest(input);
    }
    return slowSaleMissesThePayout(input, asOfDate)
        .map(
            deadlineMiss ->
                new ModeSuggestion(SELL_FAST, shortfallMissingThePayout(freeCash, deadlineMiss)))
        .orElseGet(
            () ->
                new ModeSuggestion(
                    SELL, "Free cash %s is below zero".formatted(EuroText.of(freeCash))));
  }

  private static boolean isAShortfall(BigDecimal freeCash) {
    return freeCash.compareTo(SHORTFALL_THE_ENGINE_SELLS_FOR) < 0;
  }

  private static String shortfallMissingThePayout(
      BigDecimal freeCash, SettlementTimingWarning deadlineMiss) {
    return "Free cash %s is below zero, and an index fund sale placed today settles on %s,"
            .formatted(EuroText.of(freeCash), date(deadlineMiss.sellSettlementDate()))
        + " after the PEVA/RAVA execution on "
        + date(deadlineMiss.deadlineDate());
  }

  private static ModeSuggestion byTheCashToInvest(FundTransactionInput input) {
    BigDecimal freeCash = input.freeCash();
    BigDecimal minimum = input.minTransactionThreshold();
    if (freeCash.compareTo(minimum) >= 0) {
      return new ModeSuggestion(
          BUY,
          "Free cash %s is at least the minimum transaction %s"
              .formatted(EuroText.of(freeCash), EuroText.of(minimum)));
    }
    return new ModeSuggestion(
        NO_TRADES,
        "Free cash %s is below the minimum transaction %s"
            .formatted(EuroText.of(freeCash), EuroText.of(minimum)));
  }

  private static Optional<String> hardLimitBreaches(FundTransactionInput input) {
    if (input.netAssetValue().signum() <= 0) {
      return Optional.empty();
    }
    ProjectedPortfolio held = ProjectedPortfolio.of(input, List.of());
    List<String> breaches =
        input.positionLimits().entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .filter(
                limit -> isOverItsHardLimit(held.navShareBefore(limit.getKey()), limit.getValue()))
            .map(
                limit ->
                    "%s is over its hard limit: %s of the fund's NAV, hard limit %s"
                        .formatted(
                            limit.getKey(),
                            percent(held.navShareBefore(limit.getKey())),
                            percent(limit.getValue().hardLimit())))
            .toList();
    return breaches.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", breaches));
  }

  private static boolean isOverItsHardLimit(BigDecimal share, PositionLimitSnapshot limit) {
    return positionSeverity(new Reading(share, limit.softLimit(), limit.hardLimit())) == HARD;
  }

  private Optional<SettlementTimingWarning> slowSaleMissesThePayout(
      FundTransactionInput input, LocalDate asOfDate) {
    if (!asOfDate.equals(LocalDate.now(clock.withZone(ZoneId.of(TIMEZONE))))) {
      return Optional.empty();
    }
    return settlementTimingWarningService.activeWarnings(input.fund()).stream()
        .filter(warning -> warning.type() == PEVA_DEADLINE_MISS)
        .findFirst();
  }

  private Optional<String> modelRebalanceDue(FundTransactionInput input, LocalDate asOfDate) {
    return rebalanceWindows
        .current(input.fund(), asOfDate)
        .filter(window -> !window.closed())
        .filter(window -> window.sentRebalanceOrders().isEmpty())
        .filter(RebalanceWindow::warningStarted)
        .map(
            window ->
                "The model portfolio of %s is not rebalanced yet and no Rebalance orders were sent:"
                        .formatted(date(window.modelEffectiveDate()))
                    + " deadline "
                    + date(window.deadline()));
  }

  private static String date(LocalDate date) {
    return date.format(DATE);
  }
}
