package ee.tuleva.onboarding.investment.portfolio;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ModelPortfolioAllocationRepository
    extends JpaRepository<ModelPortfolioAllocation, Long> {

  List<ModelPortfolioAllocation> findByFundAndEffectiveDate(
      TulevaFund fund, LocalDate effectiveDate);

  List<ModelPortfolioAllocation> findByIsinInAndEffectiveDateLessThanEqual(
      Collection<String> isins, LocalDate effectiveDate);

  List<ModelPortfolioAllocation> findByFundAndEffectiveDateLessThanEqual(
      TulevaFund fund, LocalDate effectiveDate);

  Optional<ModelPortfolioAllocation>
      findFirstByIsinAndProviderIsNotNullAndEffectiveDateLessThanEqualOrderByEffectiveDateDesc(
          String isin, LocalDate effectiveDate);

  // Snapshot semantics: a model portfolio is versioned as a whole, so all allocations on a given
  // effective date form one indivisible version. Returns every row from the single newest
  // effectiveDate <= :asOf. Position and fund limits are versioned the same way.
  @Query(
      """
      SELECT m FROM ModelPortfolioAllocation m
      WHERE m.fund = :fund
      AND m.effectiveDate = (
        SELECT MAX(m2.effectiveDate)
        FROM ModelPortfolioAllocation m2
        WHERE m2.fund = :fund AND m2.effectiveDate <= :asOf
      )
      """)
  List<ModelPortfolioAllocation> findLatestByFundAsOf(TulevaFund fund, LocalDate asOf);

  @Query(
      """
      SELECT m FROM ModelPortfolioAllocation m
      WHERE m.fund = :fund
      AND m.effectiveDate = (
        SELECT MAX(m2.effectiveDate)
        FROM ModelPortfolioAllocation m2
        WHERE m2.fund = :fund AND m2.effectiveDate <= :asOf
        AND m2.effectiveDate < (
          SELECT MAX(m3.effectiveDate)
          FROM ModelPortfolioAllocation m3
          WHERE m3.fund = :fund AND m3.effectiveDate <= :asOf
        )
      )
      """)
  List<ModelPortfolioAllocation> findPreviousByFundAsOf(TulevaFund fund, LocalDate asOf);

  @Query("SELECT DISTINCT m.fund FROM ModelPortfolioAllocation m WHERE m.isin = :isin")
  List<TulevaFund> findFundsWhoseModelNamed(String isin);

  @Query(
      """
      SELECT MIN(m.effectiveDate) FROM ModelPortfolioAllocation m
      WHERE m.fund = :fund
      AND m.effectiveDate > (
        SELECT MAX(named.effectiveDate)
        FROM ModelPortfolioAllocation named
        WHERE named.fund = :fund AND named.isin = :isin
      )
      """)
  Optional<LocalDate> findEffectiveDateOfFirstVersionWithout(TulevaFund fund, String isin);

  // Distinct effective dates of upcoming model-portfolio versions (a switch scheduled to take
  // effect after :asOf). Lets readiness checks (e.g. price history) run before the version goes
  // live.
  @Query(
      """
      SELECT DISTINCT m.effectiveDate FROM ModelPortfolioAllocation m
      WHERE m.fund = :fund AND m.effectiveDate > :asOf
      ORDER BY m.effectiveDate
      """)
  List<LocalDate> findFutureEffectiveDates(TulevaFund fund, LocalDate asOf);

  @Query(
      """
      SELECT a FROM ModelPortfolioAllocation a
      WHERE a.fund = :fund
        AND a.effectiveDate IN (
          SELECT DISTINCT mpa.effectiveDate FROM ModelPortfolioAllocation mpa
          WHERE mpa.fund = :fund AND mpa.effectiveDate <= :end
            AND mpa.effectiveDate >= (
              SELECT MAX(mpa2.effectiveDate) FROM ModelPortfolioAllocation mpa2
              WHERE mpa2.fund = :fund AND mpa2.effectiveDate <= :start
            )
        )
      ORDER BY a.effectiveDate, a.isin
      """)
  List<ModelPortfolioAllocation> findVersionsActiveDuringPeriod(
      TulevaFund fund, LocalDate start, LocalDate end);
}
