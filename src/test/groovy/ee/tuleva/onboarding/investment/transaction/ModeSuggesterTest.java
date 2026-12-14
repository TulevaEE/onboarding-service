package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.check.rebalance.RebalanceClosure.ClosedBy.AN_IN_LINE_NAV;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.REBALANCE_GAP;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;

import ee.tuleva.onboarding.investment.check.rebalance.RebalanceClosure;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindow;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindows;
import ee.tuleva.onboarding.investment.check.rebalance.SentRebalanceOrder;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;

@ExtendWith(MockitoExtension.class)
class ModeSuggesterTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 12, 9);
  private static final LocalDate MODEL_DATE = LocalDate.of(2026, 11, 2);
  private static final LocalDate EXECUTION_DATE = LocalDate.of(2026, 12, 10);
  private static final String WORLD = "IE00BFG1TM61";

  @Mock private RebalanceWindows rebalanceWindows;
  @Mock private SettlementTimingWarningService settlementTimingWarningService;

  private ModeSuggester suggester;

  @BeforeEach
  void setUp() {
    suggester =
        new ModeSuggester(
            rebalanceWindows,
            settlementTimingWarningService,
            Clock.fixed(Instant.parse("2026-12-09T08:00:00Z"), ZoneOffset.UTC));
  }

  @Test
  void freeCashOfAtLeastTheMinimumTransaction_suggestsBuy() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("50000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.BUY,
                "Free cash EUR 50,000.00 is at least the minimum transaction EUR 50,000.00"));
  }

  @Test
  void freeCashBetweenZeroAndTheMinimumTransaction_suggestsNoTrades() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("49999.99"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.NO_TRADES,
                "Free cash EUR 49,999.99 is below the minimum transaction EUR 50,000.00"));
  }

  @Test
  void zeroFreeCash_suggestsNoTradesRatherThanASale() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("0"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.NO_TRADES);
  }

  @Test
  void aShortfallOfACent_isNoShortfallForTheEngine_soNoTradesAreSuggested() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("-0.01"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.NO_TRADES);
  }

  @Test
  void aShortfallOfMoreThanACent_suggestsSell() {
    given(settlementTimingWarningService.activeWarnings(TUK75)).willReturn(List.of());
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("-0.02"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.SELL);
  }

  @Test
  void freeCashBelowZero_suggestsSellWhenASlowSaleStillSettlesBeforeThePayout() {
    given(settlementTimingWarningService.activeWarnings(TUK75))
        .willReturn(List.of(warning(REBALANCE_GAP)));
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("-1"), TRADE_DATE))
        .isEqualTo(new ModeSuggestion(SuggestedMode.SELL, "Free cash EUR -1.00 is below zero"));
  }

  @Test
  void freeCashBelowZero_suggestsSellFastWhenASlowSaleSettlesAfterThePayout() {
    given(settlementTimingWarningService.activeWarnings(TUK75))
        .willReturn(List.of(warning(PEVA_DEADLINE_MISS)));

    assertThat(suggester.suggest(inputWithFreeCash("-25000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.SELL_FAST,
                "Free cash EUR -25,000.00 is below zero, and an index fund sale placed today"
                    + " settles on 14.12.2026, after the PEVA/RAVA execution on 10.12.2026"));
  }

  @Test
  void
      freeCashBelowZero_inAPrepForAnotherDayThanToday_suggestsSell_becauseTodaysSettlementWarningsAreNotAboutThatDay() {
    LocalDate yesterday = TRADE_DATE.minusDays(1);
    lenient()
        .when(settlementTimingWarningService.activeWarnings(TUK75))
        .thenReturn(List.of(warning(PEVA_DEADLINE_MISS)));
    given(rebalanceWindows.current(TUK75, yesterday)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithFreeCash("-25000"), yesterday))
        .isEqualTo(
            new ModeSuggestion(SuggestedMode.SELL, "Free cash EUR -25,000.00 is below zero"));
  }

  @Test
  void aModelRebalanceInItsWarning_suggestsRebalanceOverBuy() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(window(null, List.of())));

    assertThat(suggester.suggest(inputWithFreeCash("80000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "The model portfolio of 02.11.2026 is not rebalanced yet and no Rebalance orders"
                    + " were sent: deadline 02.02.2027"));
  }

  @Test
  void aModelRebalanceInItsWarning_suggestsRebalanceOverSell_andSaysItSellsForTheShortfallToo() {
    given(settlementTimingWarningService.activeWarnings(TUK75)).willReturn(List.of());
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(window(null, List.of())));

    assertThat(suggester.suggest(inputWithFreeCash("-1"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "The model portfolio of 02.11.2026 is not rebalanced yet and no Rebalance orders"
                    + " were sent: deadline 02.02.2027; Free cash EUR -1.00 is below zero,"
                    + " Rebalance sells for it too"));
  }

  @Test
  void aModelRebalanceInItsWarning_comesBeforeSellFast_andNamesThePayoutTheSlowSaleMisses() {
    given(settlementTimingWarningService.activeWarnings(TUK75))
        .willReturn(List.of(warning(PEVA_DEADLINE_MISS)));
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(window(null, List.of())));

    assertThat(suggester.suggest(inputWithFreeCash("-25000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "The model portfolio of 02.11.2026 is not rebalanced yet and no Rebalance orders"
                    + " were sent: deadline 02.02.2027; Free cash EUR -25,000.00 is below zero,"
                    + " and an index fund sale placed today settles on 14.12.2026, after the"
                    + " PEVA/RAVA execution on 10.12.2026: Sell (fast) covers the payout first,"
                    + " Rebalance does not choose sales by when they settle"));
  }

  @Test
  void aModelChangeBeforeItsRebalanceWarning_suggestsNoRebalance_soTheCashDecides() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(windowWarningFrom(TRADE_DATE.plusDays(1))));

    assertThat(suggester.suggest(inputWithFreeCash("80000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aModelChangeBeforeItsRebalanceWarning_leavesAShortfallToSell() {
    given(settlementTimingWarningService.activeWarnings(TUK75)).willReturn(List.of());
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(windowWarningFrom(TRADE_DATE.plusDays(1))));

    assertThat(suggester.suggest(inputWithFreeCash("-1"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.SELL);
  }

  @Test
  void aModelRebalanceOnTheDayItsWarningStarts_isSuggested() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(windowWarningFrom(TRADE_DATE)));

    assertThat(suggester.suggest(inputWithFreeCash("80000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.REBALANCE);
  }

  @Test
  void aModelRebalancePastItsDeadlineWithoutOrders_isStillSuggested() {
    var pastTheDeadline =
        new RebalanceWindow(
            TUK75,
            MODEL_DATE,
            TRADE_DATE,
            new BigDecimal("0.05"),
            TRADE_DATE.minusDays(1),
            List.of(),
            null,
            List.of(),
            TRADE_DATE.minusDays(1),
            TRADE_DATE.minusDays(16));
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.of(pastTheDeadline));

    assertThat(suggester.suggest(inputWithFreeCash("80000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.REBALANCE);
  }

  @Test
  void aRebalanceWhoseOrdersWereSent_isNotSuggestedAgain() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(
            Optional.of(
                window(
                    null,
                    List.of(
                        new SentRebalanceOrder(
                            "IE00BFG1TM61", TRADE_DATE.minusDays(1), TRADE_DATE.plusDays(2))))));

    assertThat(suggester.suggest(inputWithFreeCash("80000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aClosedRebalance_isNotSuggested() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(
            Optional.of(
                window(new RebalanceClosure(TRADE_DATE.minusDays(3), AN_IN_LINE_NAV), List.of())));

    assertThat(suggester.suggest(inputWithFreeCash("80000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aPositionOverItsHardLimit_suggestsRebalanceOverBuy() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithWorldHeldAt("80000", "125000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BFG1TM61 is over its hard limit: 12.50% of the fund's NAV, hard limit"
                    + " 12.00%"));
  }

  @Test
  void aPositionOverItsHardLimit_suggestsRebalanceEvenWithoutCashToInvest() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithWorldHeldAt("10", "125000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.REBALANCE);
  }

  @Test
  void aPositionAtExactlyItsHardLimit_isNoBreach_soTheCashDecides() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithWorldHeldAt("80000", "120000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aHardLimitBreach_suggestsRebalanceBeforeSell_andSaysItSellsForTheShortfallToo() {
    given(settlementTimingWarningService.activeWarnings(TUK75)).willReturn(List.of());
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithWorldHeldAt("-1", "125000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BFG1TM61 is over its hard limit: 12.50% of the fund's NAV, hard limit 12.00%;"
                    + " Free cash EUR -1.00 is below zero, Rebalance sells for it too"));
  }

  @Test
  void aHardLimitBreach_suggestsRebalanceBeforeSellFast_andNamesThePayoutTheSlowSaleMisses() {
    given(settlementTimingWarningService.activeWarnings(TUK75))
        .willReturn(List.of(warning(PEVA_DEADLINE_MISS)));
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputWithWorldHeldAt("-1", "125000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BFG1TM61 is over its hard limit: 12.50% of the fund's NAV, hard limit 12.00%;"
                    + " Free cash EUR -1.00 is below zero, and an index fund sale placed today"
                    + " settles on 14.12.2026, after the PEVA/RAVA execution on 10.12.2026: Sell"
                    + " (fast) covers the payout first, Rebalance does not choose sales by when"
                    + " they settle"));
  }

  @Test
  void aHardLimitBreachAndAModelRebalanceInItsWarning_nameBothReasons_theBreachFirst() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(window(null, List.of())));

    assertThat(suggester.suggest(inputWithWorldHeldAt("80000", "125000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BFG1TM61 is over its hard limit: 12.50% of the fund's NAV, hard limit 12.00%;"
                    + " The model portfolio of 02.11.2026 is not rebalanced yet and no Rebalance"
                    + " orders were sent: deadline 02.02.2027"));
  }

  @Test
  void aHardLimitBreach_suggestsRebalanceEvenBeforeAModelChangesRebalanceWarning() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willReturn(Optional.of(windowWarningFrom(TRADE_DATE.plusDays(1))));

    assertThat(suggester.suggest(inputWithWorldHeldAt("80000", "125000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BFG1TM61 is over its hard limit: 12.50% of the fund's NAV, hard limit"
                    + " 12.00%"));
  }

  @Test
  void aFundWithNoAssetsYet_hasNoHardLimitBreach() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    assertThat(suggester.suggest(inputOfAFundWorth(ZERO, "80000", "0"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aPositionUnderItsHardLimitOfTheGrossAssetsButOverItOfTheNav_suggestsRebalance() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());
    var unpaidPurchases = new BigDecimal("200000");
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of(new PositionSnapshot(WORLD, new BigDecimal("100000"))))
            .modelWeights(List.of(new ModelWeight(WORLD, new BigDecimal("0.10"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(unpaidPurchases)
            .freeCash(new BigDecimal("80000"))
            .minTransactionThreshold(new BigDecimal("50000"))
            .positionLimits(
                Map.of(
                    WORLD,
                    new PositionLimitSnapshot(new BigDecimal("0.10"), new BigDecimal("0.12"))))
            .fastSellIsins(Set.of())
            .build();

    assertThat(suggester.suggest(input, TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BFG1TM61 is over its hard limit: 12.50% of the fund's NAV, hard limit 12.00%"));
  }

  @Test
  void aFundWhoseOverdraftCancelsItsPortfolioValue_isStillCheckedForHardLimitBreaches_onItsNav() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of(new PositionSnapshot(WORLD, new BigDecimal("100000"))))
            .modelWeights(List.of(new ModelWeight(WORLD, new BigDecimal("0.10"))))
            .grossPortfolioValue(ZERO)
            .appliedCash(new BigDecimal("-100000"))
            .receivables(new BigDecimal("900000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("50000"))
            .positionLimits(
                Map.of(
                    WORLD,
                    new PositionLimitSnapshot(new BigDecimal("0.05"), new BigDecimal("0.08"))))
            .fastSellIsins(Set.of())
            .build();

    assertThat(suggester.suggest(input, TRADE_DATE).mode()).isEqualTo(SuggestedMode.REBALANCE);
  }

  @Test
  void choose_withoutAChosenMode_takesTheSuggestedModeAndRecordsIt() {
    var command = command(null);
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    var choice = suggester.choose(command, inputWithFreeCash("80000"));

    assertThat(choice.mode()).isEqualTo(TransactionMode.BUY);
    assertThat(choice.suggestion().mode()).isEqualTo(SuggestedMode.BUY);
    assertThat(command.getSuggestedMode()).isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void choose_withoutAChosenMode_leavesNoModeWhenNoTradesAreSuggested() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    var choice = suggester.choose(command(null), inputWithFreeCash("10"));

    assertThat(choice.mode()).isNull();
    assertThat(choice.suggestion().mode()).isEqualTo(SuggestedMode.NO_TRADES);
  }

  @Test
  void choose_withAChosenMode_keepsItAndStillRecordsTheSuggestion() {
    var command = command(TransactionMode.SELL);
    given(rebalanceWindows.current(TUK75, TRADE_DATE)).willReturn(Optional.empty());

    var choice = suggester.choose(command, inputWithFreeCash("80000"));

    assertThat(choice.mode()).isEqualTo(TransactionMode.SELL);
    assertThat(command.getSuggestedMode()).isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void choose_withAChosenMode_keepsItWhenTheSuggestionCannotBeMade() {
    var command = command(TransactionMode.BUY);
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willThrow(new IllegalStateException("Model portfolio unreadable"));

    assertThat(suggester.choose(command, inputWithFreeCash("80000")))
        .isEqualTo(new ModeSuggester.ModeChoice(null, TransactionMode.BUY));
    assertThat(command.getSuggestedMode()).isNull();
  }

  @Test
  void
      choose_withAChosenMode_failsWhenTheDatabaseFails_sinceTheTransactionCannotCalculateAnyMore() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willThrow(new DataRetrievalFailureException("Connection lost"));

    assertThatThrownBy(
            () -> suggester.choose(command(TransactionMode.BUY), inputWithFreeCash("80000")))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void choose_withoutAChosenMode_failsWhenTheSuggestionCannotBeMade() {
    given(rebalanceWindows.current(TUK75, TRADE_DATE))
        .willThrow(new IllegalStateException("Model portfolio unreadable"));

    assertThatThrownBy(() -> suggester.choose(command(null), inputWithFreeCash("80000")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aChoiceWithAModeIsNeverRecordedAsNoTrades() {
    var choice =
        new ModeSuggester.ModeChoice(
            new ModeSuggestion(SuggestedMode.BUY, "Free cash is above the minimum"),
            TransactionMode.BUY);

    assertThatThrownBy(choice::noTrades).isInstanceOf(IllegalStateException.class);
  }

  private static TransactionCommand command(@Nullable TransactionMode mode) {
    return TransactionCommand.builder().id(1L).fund(TUK75).mode(mode).asOfDate(TRADE_DATE).build();
  }

  private static RebalanceWindow window(
      @Nullable RebalanceClosure closure, List<SentRebalanceOrder> sentOrders) {
    return window(closure, sentOrders, TRADE_DATE.minusDays(1));
  }

  private static RebalanceWindow windowWarningFrom(LocalDate warningFrom) {
    return window(null, List.of(), warningFrom);
  }

  private static RebalanceWindow window(
      @Nullable RebalanceClosure closure,
      List<SentRebalanceOrder> sentOrders,
      LocalDate warningFrom) {
    return new RebalanceWindow(
        TUK75,
        MODEL_DATE,
        TRADE_DATE,
        new BigDecimal("0.05"),
        TRADE_DATE.minusDays(1),
        List.of(),
        closure,
        sentOrders,
        LocalDate.of(2027, 2, 2),
        warningFrom);
  }

  private static SettlementTimingWarning warning(SettlementTimingWarning.Type type) {
    return new SettlementTimingWarning(
        type, TUK75, LocalDate.of(2026, 12, 14), EXECUTION_DATE, "settles late");
  }

  private static FundTransactionInput inputWithWorldHeldAt(String freeCash, String worldValue) {
    return inputOfAFundWorth(new BigDecimal("1000000"), freeCash, worldValue);
  }

  private static FundTransactionInput inputOfAFundWorth(
      BigDecimal grossValue, String freeCash, String worldValue) {
    return FundTransactionInput.builder()
        .fund(TUK75)
        .positions(List.of(new PositionSnapshot(WORLD, new BigDecimal(worldValue))))
        .modelWeights(List.of(new ModelWeight(WORLD, new BigDecimal("0.10"))))
        .grossPortfolioValue(grossValue)
        .cashBuffer(ZERO)
        .liabilities(ZERO)
        .freeCash(new BigDecimal(freeCash))
        .minTransactionThreshold(new BigDecimal("50000"))
        .positionLimits(
            Map.of(
                WORLD, new PositionLimitSnapshot(new BigDecimal("0.10"), new BigDecimal("0.12"))))
        .fastSellIsins(Set.of())
        .build();
  }

  private static FundTransactionInput inputWithFreeCash(String freeCash) {
    return FundTransactionInput.builder()
        .fund(TUK75)
        .positions(List.of())
        .modelWeights(List.of())
        .grossPortfolioValue(new BigDecimal("1000000"))
        .cashBuffer(ZERO)
        .liabilities(ZERO)
        .freeCash(new BigDecimal(freeCash))
        .minTransactionThreshold(new BigDecimal("50000"))
        .positionLimits(Map.of())
        .fastSellIsins(Set.of())
        .build();
  }
}
