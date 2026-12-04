package ee.tuleva.onboarding.investment.kid;

import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

final class KidDisclosures {

  private KidDisclosures() {}

  static void record(
      JdbcClient jdbcClient,
      TulevaFund fund,
      LocalDate disclosedFrom,
      String document,
      List<PrintedScenario> scenarios,
      List<DisclosedCost> costs) {
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_kid_disclosure (fund_code, disclosed_from, document)
            VALUES (:fundCode, :disclosedFrom, :document)
            """)
        .param("fundCode", fund.getCode())
        .param("disclosedFrom", disclosedFrom)
        .param("document", document)
        .update(keyHolder, "id");
    var disclosureId = requireNonNull(keyHolder.getKey()).longValue();
    scenarios.forEach(
        scenario ->
            jdbcClient
                .sql(
                    """
                    INSERT INTO investment_kid_disclosure_scenario
                      (disclosure_id, horizon_years, kind, amount_eur, average_return_per_year)
                    VALUES (:disclosureId, :horizonYears, :kind, :amountEur, :averageReturnPerYear)
                    """)
                .param("disclosureId", disclosureId)
                .param("horizonYears", scenario.horizonYears())
                .param("kind", scenario.scenario().name())
                .param("amountEur", scenario.amountEur())
                .param("averageReturnPerYear", scenario.averageReturnPerYear())
                .update());
    costs.forEach(
        cost ->
            jdbcClient
                .sql(
                    """
                    INSERT INTO investment_kid_disclosure_cost
                      (disclosure_id, horizon_years, total_costs_eur, annual_cost_impact,
                       return_per_year_before_costs, return_per_year_after_costs)
                    VALUES (:disclosureId, :horizonYears, :totalCostsEur, :annualCostImpact,
                            :before, :after)
                    """)
                .param("disclosureId", disclosureId)
                .param("horizonYears", cost.horizonYears())
                .param("totalCostsEur", cost.totalCostsEur())
                .param("annualCostImpact", cost.annualCostImpact())
                .param("before", cost.returnPerYearBeforeCosts())
                .param("after", cost.returnPerYearAfterCosts())
                .update());
  }
}
