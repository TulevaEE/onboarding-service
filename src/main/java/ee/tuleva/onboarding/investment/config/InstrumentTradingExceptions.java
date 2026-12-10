package ee.tuleva.onboarding.investment.config;

import static java.util.stream.Collectors.toMap;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class InstrumentTradingExceptions {

  private final JdbcClient jdbcClient;

  public Map<String, InstrumentTradingException> inForceOn(LocalDate date) {
    return jdbcClient
        .sql(
            """
            SELECT e.isin, e.effective_date, e.order_venue, e.fast_sell, e.change_id
            FROM investment_instrument_trading_exception e
            WHERE e.effective_date <= :date
            AND NOT EXISTS (
              SELECT 1 FROM investment_instrument_trading_exception n
              WHERE n.isin = e.isin
              AND n.effective_date <= :date
              AND (n.effective_date > e.effective_date
                   OR (n.effective_date = e.effective_date AND n.id > e.id)))
            """)
        .param("date", Date.valueOf(date))
        .query(
            (rs, rowNum) ->
                new InstrumentTradingException(
                    rs.getString("isin"),
                    rs.getDate("effective_date").toLocalDate(),
                    rs.getString("order_venue"),
                    rs.getObject("fast_sell", Boolean.class),
                    rs.getLong("change_id")))
        .list()
        .stream()
        .filter(InstrumentTradingException::namesASetting)
        .collect(toMap(InstrumentTradingException::isin, Function.identity()));
  }

  Optional<LocalDate> latestEffectiveDateOf(String isin) {
    return jdbcClient
        .sql(
            """
            SELECT effective_date FROM investment_instrument_trading_exception
            WHERE isin = :isin
            ORDER BY effective_date DESC
            LIMIT 1
            """)
        .param("isin", isin)
        .query(Date.class)
        .optional()
        .map(Date::toLocalDate);
  }

  void record(InstrumentTradingException exception) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_instrument_trading_exception
              (isin, effective_date, order_venue, fast_sell, change_id)
            VALUES (:isin, :effectiveDate, :orderVenue, :fastSell, :changeId)
            """)
        .param("isin", exception.isin())
        .param("effectiveDate", Date.valueOf(exception.effectiveDate()))
        .param("orderVenue", exception.orderVenue())
        .param("fastSell", exception.fastSell())
        .param("changeId", exception.changeId())
        .update();
  }
}
