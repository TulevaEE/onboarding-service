package ee.tuleva.onboarding.investment.kid;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class KidDisclosureRepository {

  private final JdbcClient jdbcClient;

  Optional<KidDisclosure> findInForceOn(TulevaFund fund, LocalDate day) {
    return jdbcClient
        .sql(
            """
            SELECT id, document, disclosed_from FROM investment_kid_disclosure
            WHERE fund_code = :fundCode AND disclosed_from <= :day
            ORDER BY disclosed_from DESC, id DESC
            LIMIT 1
            """)
        .param("fundCode", fund.getCode())
        .param("day", day)
        .query(
            (rs, rowNum) ->
                new DisclosureRow(
                    rs.getLong("id"),
                    rs.getString("document"),
                    rs.getObject("disclosed_from", LocalDate.class)))
        .optional()
        .map(
            row ->
                new KidDisclosure(
                    row.document(), row.disclosedFrom(), scenarios(row.id()), costs(row.id())));
  }

  List<ScenarioHistoryRow> findPrintedScenarioHistory(TulevaFund fund, LocalDate today) {
    return jdbcClient
        .sql(
            """
            SELECT d.disclosed_from, s.horizon_years, s.kind,
                   s.amount_eur AS printed_amount_eur,
                   s.average_return_per_year AS printed_average_return_per_year
            FROM investment_kid_disclosure d
            JOIN investment_kid_disclosure_scenario s ON s.disclosure_id = d.id
            WHERE d.fund_code = :fundCode
              AND d.disclosed_from <= :today
              AND d.id = (SELECT MAX(entered_last.id) FROM investment_kid_disclosure entered_last
                          WHERE entered_last.fund_code = d.fund_code
                            AND entered_last.disclosed_from = d.disclosed_from)
            """)
        .param("fundCode", fund.getCode())
        .param("today", today)
        .query(
            (rs, rowNum) ->
                ScenarioHistoryRow.ofKid(
                    rs.getObject("disclosed_from", LocalDate.class), PrintedScenario.fromRow(rs)))
        .list();
  }

  private List<PrintedScenario> scenarios(long disclosureId) {
    return jdbcClient
        .sql(
            """
            SELECT horizon_years, kind, amount_eur AS printed_amount_eur,
                   average_return_per_year AS printed_average_return_per_year
            FROM investment_kid_disclosure_scenario
            WHERE disclosure_id = :disclosureId
            """)
        .param("disclosureId", disclosureId)
        .query((rs, rowNum) -> PrintedScenario.fromRow(rs))
        .list()
        .stream()
        .sorted(PrintedScenario.AS_THE_KID_PRINTS_THEM)
        .toList();
  }

  private List<DisclosedCost> costs(long disclosureId) {
    return jdbcClient
        .sql(
            """
            SELECT horizon_years, total_costs_eur, annual_cost_impact,
                   return_per_year_before_costs, return_per_year_after_costs
            FROM investment_kid_disclosure_cost
            WHERE disclosure_id = :disclosureId
            ORDER BY horizon_years
            """)
        .param("disclosureId", disclosureId)
        .query(
            (rs, rowNum) ->
                new DisclosedCost(
                    rs.getInt("horizon_years"),
                    rs.getBigDecimal("total_costs_eur"),
                    rs.getBigDecimal("annual_cost_impact"),
                    rs.getBigDecimal("return_per_year_before_costs"),
                    rs.getBigDecimal("return_per_year_after_costs")))
        .list();
  }

  private record DisclosureRow(long id, String document, LocalDate disclosedFrom) {}
}
