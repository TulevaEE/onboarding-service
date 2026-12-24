package ee.tuleva.onboarding.investment.kid;

import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
class TransactionCostRepository {

  private final JdbcClient jdbcClient;

  @Transactional
  StoredTransactionCost save(
      TulevaFund fund,
      PeriodTransactionCost period,
      @Nullable KidTransactionCostFigure figure,
      List<TradeCost> trades,
      Instant calculatedAt) {
    var id = insertCalculation(fund, period, figure, calculatedAt);
    trades.forEach(trade -> insertTrade(id, trade));
    return findById(id).orElseThrow();
  }

  Optional<StoredTransactionCost> findById(long id) {
    return jdbcClient
        .sql("SELECT * FROM investment_kid_transaction_cost WHERE id = :id")
        .param("id", id)
        .query(this::stored)
        .optional();
  }

  private long insertCalculation(
      TulevaFund fund,
      PeriodTransactionCost period,
      @Nullable KidTransactionCostFigure figure,
      Instant calculatedAt) {
    var actual = figure == null ? null : figure.actualPeriod();
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_kid_transaction_cost
              (fund_code, kind, period_start, period_end, implicit_costs, direct_fees,
               traded_value, average_net_assets, actual_period_end, actual_implicit_costs,
               actual_direct_fees, actual_traded_value, actual_average_net_assets,
               estimated_cost_per_traded_value, calculated_at)
            VALUES
              (:fundCode, :kind, :periodStart, :periodEnd, :implicitCosts, :directFees,
               :tradedValue, :averageNetAssets, :actualPeriodEnd, :actualImplicitCosts,
               :actualDirectFees, :actualTradedValue, :actualAverageNetAssets,
               :estimatedCostPerTradedValue, :calculatedAt)
            """)
        .param("fundCode", fund.getCode())
        .param(
            "kind",
            (figure == null
                    ? StoredTransactionCost.Kind.ACTUAL_PERIOD
                    : StoredTransactionCost.Kind.KID_FIGURE)
                .name())
        .param("periodStart", period.from())
        .param("periodEnd", period.to())
        .param("implicitCosts", period.implicitCosts())
        .param("directFees", period.directFees())
        .param("tradedValue", period.tradedValue())
        .param("averageNetAssets", period.averageNetAssets())
        .param("actualPeriodEnd", valueOf(actual, PeriodTransactionCost::to))
        .param("actualImplicitCosts", valueOf(actual, PeriodTransactionCost::implicitCosts))
        .param("actualDirectFees", valueOf(actual, PeriodTransactionCost::directFees))
        .param("actualTradedValue", valueOf(actual, PeriodTransactionCost::tradedValue))
        .param("actualAverageNetAssets", valueOf(actual, PeriodTransactionCost::averageNetAssets))
        .param(
            "estimatedCostPerTradedValue",
            valueOf(figure, KidTransactionCostFigure::estimatedCostPerTradedValue))
        .param("calculatedAt", Timestamp.from(calculatedAt))
        .update(keyHolder, "id");
    return requireNonNull(keyHolder.getKey(), "KID transaction cost insert returned no id")
        .longValue();
  }

  private void insertTrade(long transactionCostId, TradeCost trade) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_kid_transaction_cost_trade
              (transaction_cost_id, execution_id, trade_date, isin, instrument_type, side,
               quantity, fill_price, arrival_price_date, arrival_price, direct_fees)
            VALUES
              (:transactionCostId, :executionId, :tradeDate, :isin, :instrumentType, :side,
               :quantity, :fillPrice, :arrivalPriceDate, :arrivalPrice, :directFees)
            """)
        .param("transactionCostId", transactionCostId)
        .param("executionId", trade.executionId())
        .param("tradeDate", trade.tradeDate())
        .param("isin", trade.isin())
        .param("instrumentType", trade.instrumentType().name())
        .param("side", trade.side().name())
        .param("quantity", trade.quantity())
        .param("fillPrice", trade.fillPrice())
        .param("arrivalPriceDate", trade.arrivalPriceDate())
        .param("arrivalPrice", trade.arrivalPrice())
        .param("directFees", trade.directFees())
        .update();
  }

  private StoredTransactionCost stored(ResultSet rs, int rowNum) throws SQLException {
    var id = rs.getLong("id");
    var period =
        new PeriodTransactionCost(
            rs.getObject("period_start", LocalDate.class),
            rs.getObject("period_end", LocalDate.class),
            rs.getBigDecimal("implicit_costs"),
            rs.getBigDecimal("direct_fees"),
            rs.getBigDecimal("traded_value"),
            rs.getBigDecimal("average_net_assets"));
    return new StoredTransactionCost(
        id,
        TulevaFund.fromCode(rs.getString("fund_code")),
        period,
        kidFigure(rs, period),
        tradesOf(id),
        rs.getTimestamp("calculated_at").toInstant());
  }

  private static @Nullable KidTransactionCostFigure kidFigure(
      ResultSet rs, PeriodTransactionCost sinceLaunch) throws SQLException {
    var actualPeriodEnd = rs.getObject("actual_period_end", LocalDate.class);
    if (actualPeriodEnd == null) {
      return null;
    }
    return new KidTransactionCostFigure(
        new PeriodTransactionCost(
            sinceLaunch.from(),
            actualPeriodEnd,
            rs.getBigDecimal("actual_implicit_costs"),
            rs.getBigDecimal("actual_direct_fees"),
            rs.getBigDecimal("actual_traded_value"),
            rs.getBigDecimal("actual_average_net_assets")),
        sinceLaunch.annualisedTurnover(),
        rs.getBigDecimal("estimated_cost_per_traded_value"));
  }

  private List<TradeCost> tradesOf(long transactionCostId) {
    return jdbcClient
        .sql(
            """
            SELECT * FROM investment_kid_transaction_cost_trade
            WHERE transaction_cost_id = :transactionCostId
            ORDER BY trade_date, execution_id
            """)
        .param("transactionCostId", transactionCostId)
        .query(TransactionCostRepository::trade)
        .list();
  }

  private static TradeCost trade(ResultSet rs, int rowNum) throws SQLException {
    return new TradeCost(
        rs.getLong("execution_id"),
        rs.getObject("trade_date", LocalDate.class),
        rs.getString("isin"),
        InstrumentType.valueOf(rs.getString("instrument_type")),
        TransactionType.valueOf(rs.getString("side")),
        rs.getBigDecimal("quantity"),
        rs.getBigDecimal("fill_price"),
        rs.getObject("arrival_price_date", LocalDate.class),
        rs.getBigDecimal("arrival_price"),
        rs.getBigDecimal("direct_fees"));
  }

  private static <S, T> @Nullable T valueOf(@Nullable S source, Function<S, T> value) {
    return source == null ? null : value.apply(source);
  }
}
