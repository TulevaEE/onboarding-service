package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.ORDER_SIZE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.BELOW_MINIMUM_TRADE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.NO_QUANTITY;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.QUANTITY_PRICE_MISMATCH;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_B;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.transaction.TradePrepPrice.ManualPrice;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class OrderSizeCheckTest {

  private static final BigDecimal MINIMUM = new BigDecimal("1000");
  private static final Map<String, @Nullable TradePrepPrice> PRICES =
      Map.of(
          FUND_A, new ManualPrice(new PriceOverride(FUND_A, new BigDecimal("50"), "test")),
          FUND_B, new ManualPrice(new PriceOverride(FUND_B, new BigDecimal("10"), "test")));

  @Test
  void anEtfBuyFlooredToWholeUnits_differsFromItsAmountByLessThanOneUnit_andPasses() {
    var order = etf(BUY, FUND_A, "10020").orderQuantity(new BigDecimal("200")).build();

    assertThat(OrderSizeCheck.check(List.of(order), MINIMUM, PRICES)).isEmpty();
  }

  @Test
  void anOrderBelowTheMinimumTrade_isAWarning() {
    var order = etf(BUY, FUND_A, "500").orderQuantity(new BigDecimal("10")).build();

    assertThat(OrderSizeCheck.check(List.of(order), MINIMUM, PRICES))
        .containsExactly(
            PreTradeFinding.warning(
                ORDER_SIZE,
                BELOW_MINIMUM_TRADE,
                FUND_A,
                "BUY IE00000000A1 EUR 500 is below the minimum trade EUR 1000"));
  }

  @Test
  void aFundSaleWhoseQuantityTimesPriceMissesItsAmount_isAWarning() {
    var order =
        etf(SELL, FUND_B, "1100")
            .instrumentType(FUND)
            .orderQuantity(new BigDecimal("100.000000"))
            .build();

    assertThat(OrderSizeCheck.check(List.of(order), MINIMUM, PRICES))
        .containsExactly(
            PreTradeFinding.warning(
                ORDER_SIZE,
                QUANTITY_PRICE_MISMATCH,
                FUND_B,
                "SELL IE00000000B2: quantity 100.000000 × price 10 differs from the amount EUR 1100"
                    + " by 100.00"));
  }

  @Test
  void aFundSaleSizedAtCents_passes() {
    var order =
        etf(SELL, FUND_B, "1234.57")
            .instrumentType(FUND)
            .orderQuantity(new BigDecimal("123.456789"))
            .build();

    assertThat(OrderSizeCheck.check(List.of(order), MINIMUM, PRICES)).isEmpty();
  }

  @Test
  void anEtfOrderWithoutAQuantity_isAnError_butAnAmountBasedFundBuyIsNot() {
    var etfSale = etf(SELL, FUND_A, "5000").build();
    var fundBuy = etf(BUY, FUND_B, "5000").instrumentType(FUND).build();

    assertThat(OrderSizeCheck.check(List.of(etfSale, fundBuy), MINIMUM, PRICES))
        .containsExactly(
            PreTradeFinding.error(
                ORDER_SIZE,
                NO_QUANTITY,
                FUND_A,
                "SELL IE00000000A1 has no quantity, it cannot be sent"));
  }

  @Test
  void anOrderWithoutAResolvedPrice_isNotComparedWithItsAmount() {
    var order = etf(BUY, "IE00000000D4", "5000").orderQuantity(new BigDecimal("1")).build();

    assertThat(OrderSizeCheck.check(List.of(order), MINIMUM, PRICES)).isEmpty();
  }
}
