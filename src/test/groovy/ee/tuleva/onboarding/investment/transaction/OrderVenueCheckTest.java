package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static ee.tuleva.onboarding.investment.transaction.OrderType.NAV;
import static ee.tuleva.onboarding.investment.transaction.OrderType.RISK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.VENUE_AND_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ETF_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.VENUE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_B;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_C;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OrderVenueCheckTest {

  private static final Map<String, OrderVenue> MODEL_VENUES = Map.of(FUND_A, FT, FUND_B, SEB);

  @Test
  void ordersAtTheVenuesTheModelNames_pass() {
    var orders =
        List.of(
            etf(BUY, FUND_A, "5000").orderVenue(FT).build(),
            etf(BUY, FUND_B, "5000").orderVenue(SEB).build(),
            etf(BUY, FUND_C, "5000").instrumentType(FUND).orderVenue(SEB).build());

    assertThat(OrderVenueCheck.venues(orders, MODEL_VENUES, Map.of())).isEmpty();
  }

  @Test
  void anEtfRoutedThroughSebInsteadOfTheModelsVenue_isAWarning() {
    var orders = List.of(etf(BUY, FUND_A, "5000").orderVenue(SEB).build());

    assertThat(OrderVenueCheck.venues(orders, MODEL_VENUES, Map.of()))
        .containsExactly(
            PreTradeFinding.warning(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_A,
                "ETF IE00000000A1 goes through SEB, the model names FT"));
  }

  @Test
  void anEtfSentToFtWhenTheModelNamesSeb_andAnIndexFundSentToFt_areErrors() {
    var orders =
        List.of(
            etf(BUY, FUND_B, "5000").orderVenue(FT).build(),
            etf(BUY, FUND_C, "5000").instrumentType(FUND).orderVenue(FT).build());

    assertThat(OrderVenueCheck.venues(orders, MODEL_VENUES, Map.of()))
        .containsExactly(
            PreTradeFinding.error(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_B,
                "ETF IE00000000B2 goes to FT, the model names SEB"),
            PreTradeFinding.error(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_C,
                "Index fund IE00000000C3 goes to FT, index funds go through SEB"));
  }

  @Test
  void anEtfTheRunsVenueOverrideSendsAwayFromTheModelsVenue_isAWarningNamingTheOverride() {
    var orders =
        List.of(
            etf(BUY, FUND_B, "5000").orderVenue(FT).build(),
            etf(BUY, FUND_A, "5000").orderVenue(SEB).build(),
            etf(BUY, FUND_C, "5000").orderVenue(FT).build());

    assertThat(
            OrderVenueCheck.venues(
                orders, MODEL_VENUES, Map.of(FUND_B, FT, FUND_A, SEB, FUND_C, FT)))
        .containsExactly(
            PreTradeFinding.warning(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_A,
                "ETF IE00000000A1 goes to SEB by the run's venue override, the model names FT"),
            PreTradeFinding.warning(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_B,
                "ETF IE00000000B2 goes to FT by the run's venue override, the model names SEB"),
            PreTradeFinding.warning(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_C,
                "ETF IE00000000C3 goes to FT by the run's venue override, the model names no"
                    + " venue"));
  }

  @Test
  void anEtfOverriddenToTheModelsOwnVenue_passes() {
    var orders = List.of(etf(BUY, FUND_A, "5000").orderVenue(FT).build());

    assertThat(OrderVenueCheck.venues(orders, MODEL_VENUES, Map.of(FUND_A, FT))).isEmpty();
  }

  @Test
  void anEtfAtAVenueNeitherTheModelNorTheOverrideNames_staysAnError() {
    var orders = List.of(etf(BUY, FUND_B, "5000").orderVenue(FT).build());

    assertThat(OrderVenueCheck.venues(orders, MODEL_VENUES, Map.of(FUND_B, SEB)))
        .containsExactly(
            PreTradeFinding.error(
                VENUE_AND_ORDER_TYPE,
                VENUE,
                FUND_B,
                "ETF IE00000000B2 goes to FT, the model names SEB and the run's venue override"
                    + " SEB"));
  }

  @Test
  void anEtfOrderSwitchedToRisk_isAWarning_whileMocAndNavPass() {
    var orders =
        List.of(
            etf(BUY, FUND_A, "5000").orderType(RISK).build(),
            etf(BUY, FUND_B, "5000").orderType(MOC).build(),
            etf(BUY, FUND_C, "5000").orderType(NAV).build());

    assertThat(OrderVenueCheck.orderTypes(orders))
        .containsExactly(
            PreTradeFinding.warning(
                VENUE_AND_ORDER_TYPE,
                ETF_ORDER_TYPE,
                FUND_A,
                "BUY IE00000000A1 goes out as RISK, not MOC or closing NAV (sisekord 4 p 2.10.2):"
                    + " say why in the order email"));
  }
}
