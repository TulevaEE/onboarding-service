package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.LIMITS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CASH_NOT_CHECKED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CHECK_NOT_RUN;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TechnicalBreachTest {

  private static final String ISIN = "IE00000000A1";
  private static final String OTHER_ISIN = "IE00000000B2";
  private static final Instant MARKED_AT = Instant.parse("2026-12-09T09:00:00Z");
  private static final PreTradeFinding OVER_THE_HARD_LIMIT =
      PreTradeFinding.error(LIMITS, POSITION_LIMIT, ISIN, "Over its hard limit: " + ISIN);
  private static final PreTradeFinding BELOW_RESERVE_HARD =
      PreTradeFinding.error(
          CASH_AFTER_TRADES, PreTradeFindingKind.CASH_AFTER_TRADES, null, "Below reserve_hard");

  @Test
  void aPositionLimitMarkCoversTheHardLimitErrorOfItsOwnInstrumentOnly() {
    TechnicalBreach mark = mark(POSITION_LIMIT, ISIN);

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
    TechnicalBreach mark = mark(POSITION_LIMIT, ISIN);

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
            TechnicalBreach.warningFor(
                List.of(mark(PreTradeFindingKind.CASH_AFTER_TRADES, null), mark),
                OVER_THE_HARD_LIMIT))
        .isEqualTo(mark.warningFor(OVER_THE_HARD_LIMIT));
  }

  @Test
  void aMarkOfTheSameBreachReplacesTheEarlierOne_andAnotherBreachsMarkStays() {
    TechnicalBreach first = mark(POSITION_LIMIT, ISIN);
    TechnicalBreach cash = mark(PreTradeFindingKind.CASH_AFTER_TRADES, null);
    TechnicalBreach other = mark(POSITION_LIMIT, OTHER_ISIN);
    TechnicalBreach again =
        new TechnicalBreach(POSITION_LIMIT, ISIN, "Another reason", "operator-7", MARKED_AT);

    assertThat(
            TechnicalBreach.replacingTheSameBreach(
                TechnicalBreach.replacingTheSameBreach(List.of(first, cash, other), again), cash))
        .containsExactly(other, again, cash);
  }

  private static TechnicalBreach mark(PreTradeFindingKind kind, String isin) {
    return new TechnicalBreach(kind, isin, "Price published late", "operator-1", MARKED_AT);
  }
}
