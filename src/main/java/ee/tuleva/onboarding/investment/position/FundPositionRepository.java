package ee.tuleva.onboarding.investment.position;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FundPositionRepository extends JpaRepository<FundPosition, Long> {

  boolean existsByNavDateAndFundAndAccountName(
      LocalDate navDate, TulevaFund fund, String accountName);

  boolean existsByNavDateAndFundAndAccountTypeAndAccountName(
      LocalDate navDate, TulevaFund fund, AccountType accountType, String accountName);

  Optional<FundPosition> findByNavDateAndFundAndAccountTypeAndAccountName(
      LocalDate navDate, TulevaFund fund, AccountType accountType, String accountName);

  FundPosition findByNavDateAndFundAndAccountName(
      LocalDate navDate, TulevaFund fund, String accountName);

  List<FundPosition> findByNavDateAndFundAndAccountType(
      LocalDate navDate, TulevaFund fund, AccountType accountType);

  List<FundPosition> findByNavDateAndFund(LocalDate navDate, TulevaFund fund);

  @Query("SELECT MAX(fp.navDate) FROM FundPosition fp WHERE fp.fund = :fund")
  Optional<LocalDate> findLatestNavDateByFund(TulevaFund fund);

  @Query(
      """
      SELECT MAX(fp.navDate) FROM FundPosition fp
      WHERE fp.accountId = :accountId AND fp.accountType = :accountType
        AND (fp.quantity IS NULL OR fp.quantity <> 0)
      """)
  Optional<LocalDate> findLatestNavDateHeld(String accountId, AccountType accountType);

  @Query(
      """
      SELECT MAX(fp.navDate) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.accountType = :accountType
      """)
  Optional<LocalDate> findLatestNavDateReporting(TulevaFund fund, AccountType accountType);

  @Query(
      """
      SELECT DISTINCT fp.fund FROM FundPosition fp
      WHERE fp.accountId = :accountId AND fp.accountType = :accountType
        AND (fp.quantity IS NULL OR fp.quantity <> 0)
      """)
  List<TulevaFund> findFundsThatHeld(String accountId, AccountType accountType);

  @Query(
      """
      SELECT COUNT(DISTINCT fp.navDate) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.accountType = :accountType AND fp.navDate > :since
      """)
  long countNavDatesReportingAfter(TulevaFund fund, AccountType accountType, LocalDate since);

  @Query(
      """
      SELECT fp.marketValue FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.accountId = :accountId AND fp.navDate <= :asOfDate
      ORDER BY fp.navDate DESC
      LIMIT 1
      """)
  Optional<BigDecimal> findMarketValueByFundAndAccountId(
      TulevaFund fund, String accountId, LocalDate asOfDate);

  @Query(
      """
      SELECT COALESCE(SUM(fp.marketValue), 0) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.navDate = (
          SELECT MAX(fp2.navDate) FROM FundPosition fp2
          WHERE fp2.fund = :fund AND fp2.navDate <= :asOfDate
      )
      """)
  BigDecimal sumMarketValueByFund(TulevaFund fund, LocalDate asOfDate);

  @Query(
      """
      SELECT MAX(fp.navDate) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.navDate <= :asOfDate
      """)
  Optional<LocalDate> findLatestNavDateByFundAndAsOfDate(TulevaFund fund, LocalDate asOfDate);

  @Query(
      """
      SELECT MAX(fp.reportDate) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.navDate = :navDate
      """)
  Optional<LocalDate> findReportDate(TulevaFund fund, LocalDate navDate);

  @Query(
      """
      SELECT COALESCE(SUM(fp.marketValue), 0) FROM FundPosition fp
      WHERE fp.fund = :fund
      AND fp.navDate = :navDate
      AND fp.accountType IN :accountTypes
      """)
  BigDecimal sumMarketValueByFundAndAccountTypes(
      TulevaFund fund, LocalDate navDate, List<AccountType> accountTypes);

  Optional<FundPosition> findByNavDateAndFundAndAccountTypeAndAccountId(
      LocalDate navDate, TulevaFund fund, AccountType accountType, String accountId);

  // The unit-flow rows the custodian reports carry the fund's own ISIN, and the NAV calculation
  // takes those from our register rather than from the custodian - see getPendingSubscriptions.
  // Excluding them leaves exactly what the custodian is the source of truth for.
  @Query(
      """
      SELECT fp FROM FundPosition fp
      WHERE fp.fund = :fund
      AND fp.navDate = :navDate
      AND (fp.accountId IS NULL OR fp.accountId <> :unitFlowAccountId)
      """)
  List<FundPosition> findCustodianSourced(
      TulevaFund fund, LocalDate navDate, String unitFlowAccountId);

  @Query(
      """
      SELECT MAX(COALESCE(fp.updatedAt, fp.createdAt)) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.navDate = :navDate
      """)
  Optional<Instant> findLastWrittenAt(TulevaFund fund, LocalDate navDate);

  @Query(
      """
      SELECT MAX(COALESCE(fp.updatedAt, fp.createdAt)) FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.navDate = :navDate
        AND fp.accountType <> ee.tuleva.onboarding.investment.position.AccountType.FEE
      """)
  Optional<Instant> findLastImportedAt(TulevaFund fund, LocalDate navDate);

  @Query(
      "SELECT DISTINCT fp.navDate FROM FundPosition fp WHERE fp.fund = :fund ORDER BY fp.navDate")
  List<LocalDate> findDistinctNavDatesByFund(TulevaFund fund);

  @Query(
      """
      SELECT DISTINCT fp.navDate FROM FundPosition fp
      WHERE fp.fund = :fund AND fp.navDate BETWEEN :from AND :to
      ORDER BY fp.navDate
      """)
  List<LocalDate> findDistinctNavDatesByFundBetween(TulevaFund fund, LocalDate from, LocalDate to);

  @Query(
      """
      SELECT MAX(fp.navDate) FROM FundPosition fp
      WHERE fp.navDate <= :asOfDate AND fp.accountType = 'SECURITY'
      """)
  Optional<LocalDate> findLatestSecurityNavDateUpTo(LocalDate asOfDate);

  @Query(
      """
      SELECT COALESCE(SUM(fp.marketValue), 0) FROM FundPosition fp
      WHERE fp.navDate = :navDate AND fp.accountType = 'SECURITY'
      """)
  BigDecimal sumSecurityMarketValueAllFunds(LocalDate navDate);
}
