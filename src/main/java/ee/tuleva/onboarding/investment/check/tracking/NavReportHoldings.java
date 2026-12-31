package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class NavReportHoldings {

  private final JdbcClient jdbcClient;

  HoldingsAtNav find(TulevaFund fund, LocalDate navDate) {
    var lines =
        jdbcClient
            .sql(
                """
                SELECT account_id, quantity, market_price, price_date, market_value
                FROM nav_report
                WHERE fund_code = :fundCode
                  AND nav_date = :navDate
                  AND account_type = 'SECURITY'
                  AND calculation_id = (
                    SELECT calculation_id FROM nav_report
                    WHERE fund_code = :fundCode AND nav_date = :navDate
                    ORDER BY id DESC LIMIT 1)
                """)
            .param("fundCode", fund.getCode())
            .param("navDate", navDate)
            .query(
                (rs, rowNum) ->
                    new Line(
                        rs.getString("account_id"),
                        rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("market_price"),
                        rs.getObject("price_date", LocalDate.class),
                        rs.getBigDecimal("market_value")))
            .list();
    return new HoldingsAtNav(lines);
  }
}
