package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.MathContext.DECIMAL64;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TradeCostTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 3, 10);

  @Test
  void anEtfBoughtAboveTheCloseCostsTheDifferenceTimesTheUnits() {
    var trade = trade(ETF, BUY, "100", "10.02", "10.00", "0");

    assertThat(trade.implicitCost()).isEqualByComparingTo("2.00");
  }

  @Test
  void anEtfSoldBelowTheCloseCostsTheDifferenceTimesTheUnits() {
    var trade = trade(ETF, SELL, "100", "9.97", "10.00", "0");

    assertThat(trade.implicitCost()).isEqualByComparingTo("3.00");
  }

  @Test
  void anEtfBoughtBelowTheCloseHasANegativeCost() {
    var trade = trade(ETF, BUY, "100", "9.99", "10.00", "0");

    assertThat(trade.implicitCost()).isEqualByComparingTo("-1.00");
  }

  @Test
  void aFundTradeCostsItsGapToTheNavWhicheverWayTheGapGoes() {
    var boughtBelowTheNav = trade(FUND, BUY, "100", "9.99", "10.00", "0");
    var soldAboveTheNav = trade(FUND, SELL, "100", "10.01", "10.00", "0");

    assertThat(boughtBelowTheNav.implicitCost()).isEqualByComparingTo("1.00");
    assertThat(soldAboveTheNav.implicitCost()).isEqualByComparingTo("1.00");
  }

  @Test
  void directFeesAddToTheCost() {
    var trade = trade(ETF, BUY, "100", "10.02", "10.00", "0.50");

    assertThat(trade.costCountingOnlyCosts()).isEqualByComparingTo("2.50");
  }

  @Test
  void aFillCheaperThanTheCloseCountsAsNoCostWhenOnlyCostsCount() {
    var trade = trade(ETF, BUY, "100", "9.99", "10.00", "0.50");

    assertThat(trade.costCountingOnlyCosts()).isEqualByComparingTo("0.50");
  }

  @Test
  void theCostPerTradedValueDividesByTheAmountPaid() {
    var trade = trade(FUND, BUY, "1000", "10.006", "10.000", "0");

    assertThat(trade.tradedValue()).isEqualByComparingTo("10006");
    assertThat(trade.costPerTradedValue())
        .isEqualByComparingTo(new BigDecimal("6").divide(new BigDecimal("10006"), DECIMAL64));
  }

  static TradeCost trade(
      InstrumentType instrumentType,
      TransactionType side,
      String quantity,
      String fillPrice,
      String arrivalPrice,
      String directFees) {
    return trade(
        TRADE_DATE,
        "IE00BFG1TM61",
        instrumentType,
        side,
        quantity,
        fillPrice,
        arrivalPrice,
        directFees);
  }

  static TradeCost trade(
      LocalDate tradeDate,
      String isin,
      InstrumentType instrumentType,
      TransactionType side,
      String quantity,
      String fillPrice,
      String arrivalPrice) {
    return trade(tradeDate, isin, instrumentType, side, quantity, fillPrice, arrivalPrice, "0");
  }

  private static TradeCost trade(
      LocalDate tradeDate,
      String isin,
      InstrumentType instrumentType,
      TransactionType side,
      String quantity,
      String fillPrice,
      String arrivalPrice,
      String directFees) {
    return new TradeCost(
        1L,
        tradeDate,
        isin,
        instrumentType,
        side,
        new BigDecimal(quantity),
        new BigDecimal(fillPrice),
        tradeDate,
        new BigDecimal(arrivalPrice),
        new BigDecimal(directFees));
  }
}
