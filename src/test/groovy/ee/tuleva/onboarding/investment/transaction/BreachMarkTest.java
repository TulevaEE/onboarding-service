package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.LIMITS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CASH_NOT_CHECKED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CHECK_NOT_RUN;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.ValueInstantiationException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BreachMarkTest {

  private static final String ISIN = "IE00000000A1";
  private static final String OTHER_ISIN = "IE00000000B2";
  private static final Instant MARKED_AT = Instant.parse("2026-12-09T09:00:00Z");
  private static final LocalDate REBALANCE_ON = LocalDate.of(2026, 12, 11);
  private static final RebalanceDeadline DEADLINE =
      new RebalanceDeadline(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 11));
  private static final PreTradeFinding OVER_THE_HARD_LIMIT =
      PreTradeFinding.error(LIMITS, POSITION_LIMIT, ISIN, "Over its hard limit: " + ISIN);
  private static final PreTradeFinding BELOW_RESERVE_HARD =
      PreTradeFinding.error(
          CASH_AFTER_TRADES, PreTradeFindingKind.CASH_AFTER_TRADES, null, "Below reserve_hard");

  @Test
  void aPositionLimitMarkCoversTheHardLimitErrorOfItsOwnInstrumentOnly() {
    BreachMark mark = mark(POSITION_LIMIT, ISIN);

    assertThat(mark.covers(OVER_THE_HARD_LIMIT)).isTrue();
    assertThat(
            mark.covers(
                PreTradeFinding.error(LIMITS, POSITION_LIMIT, OTHER_ISIN, "Over: " + OTHER_ISIN)))
        .isFalse();
    assertThat(mark.covers(PreTradeFinding.warning(LIMITS, POSITION_LIMIT, ISIN, "Over soft")))
        .isFalse();
  }

  @Test
  void aCashMarkCoversTheFundsBelowReserveHardError() {
    assertThat(mark(PreTradeFindingKind.CASH_AFTER_TRADES, null).covers(BELOW_RESERVE_HARD))
        .isTrue();
  }

  @Test
  void aMarkOfAKindThatIsNoBreachCoversNothing_evenWhenTheFindingIsOfThatKind() {
    assertThat(
            mark(CASH_NOT_CHECKED, null)
                .covers(
                    PreTradeFinding.error(
                        CASH_AFTER_TRADES, CASH_NOT_CHECKED, null, "Not checked")))
        .isFalse();
    assertThat(
            mark(OWNERSHIP_LIMIT, ISIN)
                .covers(PreTradeFinding.error(LIMITS, OWNERSHIP_LIMIT, ISIN, "Ownership")))
        .isFalse();
    assertThat(
            mark(CHECK_NOT_RUN, null)
                .covers(PreTradeFinding.error(LIMITS, CHECK_NOT_RUN, null, "C2 could not run")))
        .isFalse();
  }

  @Test
  void aCoveredErrorReadsAsAWarningNamingWhoMarkedItAndWhy_andAnythingElseHasNoWarning() {
    BreachMark mark = mark(POSITION_LIMIT, ISIN);

    assertThat(mark.warningFor(OVER_THE_HARD_LIMIT))
        .contains(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                ISIN,
                "Marked as a technical breach by operator-1: Price published late. Over its hard"
                    + " limit: "
                    + ISIN));
    assertThat(mark.warningFor(BELOW_RESERVE_HARD)).isEmpty();
    assertThat(
            BreachMark.warningFor(
                List.of(mark(PreTradeFindingKind.CASH_AFTER_TRADES, null), mark),
                OVER_THE_HARD_LIMIT))
        .isEqualTo(mark.warningFor(OVER_THE_HARD_LIMIT));
  }

  @Test
  void aMarkOfTheSameBreachReplacesTheEarlierOne_andAnotherBreachsMarkStays() {
    BreachMark first = mark(POSITION_LIMIT, ISIN);
    BreachMark cash = mark(PreTradeFindingKind.CASH_AFTER_TRADES, null);
    BreachMark other = mark(POSITION_LIMIT, OTHER_ISIN);
    BreachMark again =
        BreachMark.technical(POSITION_LIMIT, ISIN, "Another reason", "operator-7", MARKED_AT);

    assertThat(
            BreachMark.replacingTheSameBreach(
                BreachMark.replacingTheSameBreach(List.of(first, cash, other), again), cash))
        .containsExactly(other, again, cash);
  }

  @Test
  void aRealBreachCoversOnlyTheHardLimitErrorOfItsOwnInstrument_neverCashOrOwnership() {
    BreachMark mark = realBreach(ISIN);

    assertThat(mark.covers(OVER_THE_HARD_LIMIT)).isTrue();
    assertThat(
            mark.covers(
                PreTradeFinding.error(LIMITS, POSITION_LIMIT, OTHER_ISIN, "Over: " + OTHER_ISIN)))
        .isFalse();
    assertThat(mark.covers(BELOW_RESERVE_HARD)).isFalse();
    assertThat(mark.covers(PreTradeFinding.error(LIMITS, OWNERSHIP_LIMIT, ISIN, "Ownership")))
        .isFalse();
  }

  @Test
  void aStoredRealBreachOfAnotherKindThanThePositionLimit_coversNothing() {
    BreachMark realCashBreach =
        new BreachMark(
            BreachMarkType.REAL_REBALANCE_FOLLOWS,
            PreTradeFindingKind.CASH_AFTER_TRADES,
            null,
            "The payout goes first",
            DEADLINE.firstDetectedOn(),
            DEADLINE.dueOn(),
            REBALANCE_ON,
            "operator-1",
            MARKED_AT);

    assertThat(realCashBreach.covers(BELOW_RESERVE_HARD)).isFalse();
  }

  @Test
  void aRealBreachAppliesOnlyToABatchThatBuysNoneOfItsInstrument_aTechnicalOneToAnyBatch() {
    var sellsIt = List.of(order(SELL, ISIN), order(BUY, OTHER_ISIN));
    var buysIt = List.of(order(SELL, OTHER_ISIN), order(BUY, ISIN));
    var sellsAndBuysIt = List.of(order(SELL, ISIN), order(BUY, ISIN));

    assertThat(realBreach(ISIN).appliesTo(sellsIt)).isTrue();
    assertThat(realBreach(ISIN).appliesTo(buysIt)).isFalse();
    assertThat(realBreach(ISIN).appliesTo(sellsAndBuysIt)).isFalse();
    assertThat(mark(POSITION_LIMIT, ISIN).appliesTo(buysIt)).isTrue();
  }

  @Test
  void aRealBreachReadsAsAWarningNamingWhoMarkedItWhyAndWhenTheRebalanceFollows() {
    assertThat(realBreach(ISIN).warningFor(OVER_THE_HARD_LIMIT))
        .contains(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                ISIN,
                "Marked as a real breach by operator-1, first detected on 09.12.2026, Rebalance"
                    + " follows on 11.12.2026: The payout goes first. Over its hard limit: "
                    + ISIN));
  }

  @Test
  void markingTheSameBreachRealReplacesItsTechnicalMark() {
    assertThat(
            BreachMark.replacingTheSameBreach(
                List.of(mark(POSITION_LIMIT, ISIN)), realBreach(ISIN)))
        .containsExactly(realBreach(ISIN));
  }

  @ParameterizedTest
  @ValueSource(strings = {"firstDetectedOn", "rebalanceDueOn", "rebalanceOn"})
  void aStoredRealBreachWithoutOneOfItsDays_cannotBeRead(String missingDay) {
    ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    ObjectNode stored = mapper.valueToTree(realBreach(ISIN));
    stored.remove(missingDay);

    assertThatThrownBy(() -> mapper.treeToValue(stored, BreachMark.class))
        .isInstanceOf(ValueInstantiationException.class);
  }

  @Test
  void aMarkStoredBeforeRealBreachesExisted_readsAsTechnical() throws Exception {
    String storedInProduction =
        """
        {"kind": "POSITION_LIMIT", "isin": "IE00000000A1", "reason": "Price published late",
         "markedBy": "operator-1", "markedAt": "2026-12-09T09:00:00Z"}
        """;

    assertThat(
            new ObjectMapper()
                .findAndRegisterModules()
                .readValue(storedInProduction, BreachMark.class))
        .isEqualTo(mark(POSITION_LIMIT, ISIN));
  }

  private static BreachMark realBreach(String isin) {
    return BreachMark.realWithRebalanceOn(
        REBALANCE_ON, DEADLINE, isin, "The payout goes first", "operator-1", MARKED_AT);
  }

  private static TransactionOrder order(TransactionType side, String isin) {
    return TransactionOrder.builder().transactionType(side).instrumentIsin(isin).build();
  }

  private static BreachMark mark(PreTradeFindingKind kind, String isin) {
    return BreachMark.technical(kind, isin, "Price published late", "operator-1", MARKED_AT);
  }
}
