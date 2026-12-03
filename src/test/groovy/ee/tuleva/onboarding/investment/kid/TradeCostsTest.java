package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.TradeCostTest.trade;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.MathContext.DECIMAL64;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class TradeCostsTest {

  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate FIRST_HALF_YEAR_ENDS = LocalDate.of(2026, 8, 1);
  private static final LocalDate DATA_DATE = LocalDate.of(2026, 12, 31);
  private static final String ETF_ISIN = "IE000F60HVH9";
  private static final String FUND_ISIN = "IE00BFG1TM61";

  @Test
  void aPeriodSumsOnlyTheTradesInsideIt() {
    var trades =
        new TradeCosts(
            List.of(
                trade(LocalDate.of(2026, 3, 2), ETF_ISIN, ETF, BUY, "100", "10.02", "10.00"),
                trade(LocalDate.of(2026, 9, 1), ETF_ISIN, ETF, SELL, "50", "9.90", "10.00")));

    var firstHalfYear = trades.over(LAUNCH, FIRST_HALF_YEAR_ENDS, new BigDecimal("20000000"));

    assertThat(firstHalfYear)
        .isEqualTo(
            new PeriodTransactionCost(
                LAUNCH,
                FIRST_HALF_YEAR_ENDS,
                new BigDecimal("2.00"),
                BigDecimal.ZERO,
                new BigDecimal("1002.00"),
                new BigDecimal("20000000")));
  }

  @Test
  void refusesAPeriodWithoutTrades() {
    var trades =
        new TradeCosts(
            List.of(trade(LocalDate.of(2026, 9, 1), ETF_ISIN, ETF, BUY, "100", "10", "10")));

    assertThatThrownBy(() -> trades.over(LAUNCH, FIRST_HALF_YEAR_ENDS, new BigDecimal("20000000")))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void theEstimateWeighsEtfCostsAndTheLargestFundGapOfTheYearByTradedValue() {
    var etfAtTheClose = trade(LocalDate.of(2026, 3, 2), ETF_ISIN, ETF, BUY, "85", "10.00", "10.00");
    var fundInTheFirstHalfYear =
        trade(LocalDate.of(2026, 3, 2), FUND_ISIN, FUND, BUY, "15", "10.006", "10.000");
    var fundWithTheLargestGapLater =
        trade(LocalDate.of(2026, 10, 1), FUND_ISIN, FUND, BUY, "10", "10.01", "10.00");
    var trades =
        new TradeCosts(List.of(etfAtTheClose, fundInTheFirstHalfYear, fundWithTheLargestGapLater));

    var estimate =
        trades.estimatedCostPerTradedValue(LAUNCH, FIRST_HALF_YEAR_ENDS, LAUNCH, DATA_DATE);

    var actualTradedValue = new BigDecimal("850.00").add(new BigDecimal("150.090"));
    var largestFundGap = new BigDecimal("0.10").divide(new BigDecimal("100.10"), DECIMAL64);
    assertThat(estimate)
        .isEqualByComparingTo(
            new BigDecimal("150.090")
                .multiply(largestFundGap)
                .divide(actualTradedValue, DECIMAL64));
  }

  @Test
  void anEtfFillCheaperThanTheCloseDoesNotLowerTheEstimate() {
    var cheaperThanTheClose =
        trade(LocalDate.of(2026, 3, 2), ETF_ISIN, ETF, BUY, "100", "9.99", "10.00");
    var dearerThanTheClose =
        trade(LocalDate.of(2026, 3, 3), ETF_ISIN, ETF, BUY, "100", "10.01", "10.00");
    var trades = new TradeCosts(List.of(cheaperThanTheClose, dearerThanTheClose));

    var estimate =
        trades.estimatedCostPerTradedValue(LAUNCH, FIRST_HALF_YEAR_ENDS, LAUNCH, DATA_DATE);

    assertThat(estimate)
        .isEqualByComparingTo(new BigDecimal("1.00").divide(new BigDecimal("2000"), DECIMAL64));
  }

  @Test
  void refusesToEstimateWithoutTradesInTheActualPeriod() {
    var trades =
        new TradeCosts(
            List.of(trade(LocalDate.of(2026, 9, 1), ETF_ISIN, ETF, BUY, "100", "10", "10")));

    assertThatThrownBy(
            () ->
                trades.estimatedCostPerTradedValue(LAUNCH, FIRST_HALF_YEAR_ENDS, LAUNCH, DATA_DATE))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAFundTradedInTheActualPeriodButNotInTheLastYear() {
    var trades =
        new TradeCosts(
            List.of(
                trade(LocalDate.of(2026, 3, 2), FUND_ISIN, FUND, BUY, "15", "10.006", "10.000")));

    assertThatThrownBy(
            () ->
                trades.estimatedCostPerTradedValue(
                    LAUNCH, FIRST_HALF_YEAR_ENDS, LocalDate.of(2026, 4, 1), DATA_DATE))
        .isInstanceOf(KidCalculationRefusedException.class);
  }
}
