package ee.tuleva.onboarding.savings.fund.nav;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface NavReportRepository extends JpaRepository<NavReportRow, Long> {

  @Query(
      value =
          """
          SELECT market_price FROM nav_report
          WHERE nav_date = :navDate AND fund_code = :fundCode
            AND account_type = :accountType
            AND published_at IS NOT NULL
          ORDER BY published_at DESC, id DESC LIMIT 1
          """,
      nativeQuery = true)
  Optional<BigDecimal> findPublishedNavPerUnit(
      @Param("navDate") LocalDate navDate,
      @Param("fundCode") String fundCode,
      @Param("accountType") String accountType);

  @Query(
      value =
          """
          SELECT market_price FROM nav_report
          WHERE nav_date = :navDate AND fund_code = :fundCode
            AND account_type = :accountType
          ORDER BY id DESC LIMIT 1
          """,
      nativeQuery = true)
  Optional<BigDecimal> findLatestNavPerUnit(
      @Param("navDate") LocalDate navDate,
      @Param("fundCode") String fundCode,
      @Param("accountType") String accountType);

  @Query(
      value =
          """
          SELECT MAX(nav_date) FROM nav_report
          WHERE fund_code = :fundCode
            AND account_type = :accountType
            AND nav_date <= :asOfDate
          """,
      nativeQuery = true)
  Optional<LocalDate> findLatestNavDateByFundAndAccountTypeOnOrBefore(
      @Param("fundCode") String fundCode,
      @Param("accountType") String accountType,
      @Param("asOfDate") LocalDate asOfDate);

  @Query(
      value =
          """
          SELECT MAX(nav_date) FROM nav_report
          WHERE fund_code = :fundCode
            AND nav_date <= :asOfDate
            AND published_at IS NOT NULL
          """,
      nativeQuery = true)
  Optional<LocalDate> findLatestPublishedNavDateByFundOnOrBefore(
      @Param("fundCode") String fundCode, @Param("asOfDate") LocalDate asOfDate);

  @Query(
      value =
          """
          SELECT * FROM nav_report
          WHERE nav_date = :navDate AND fund_code = :fundCode
            AND calculation_id = (
              SELECT calculation_id FROM nav_report
              WHERE nav_date = :navDate AND fund_code = :fundCode
                AND published_at IS NOT NULL
              ORDER BY id DESC LIMIT 1)
          ORDER BY id
          """,
      nativeQuery = true)
  List<NavReportRow> findLatestByNavDateAndFundCode(
      @Param("navDate") LocalDate navDate, @Param("fundCode") String fundCode);

  @Query(
      value =
          """
          SELECT CASE WHEN EXISTS (
            SELECT 1 FROM nav_report
            WHERE nav_date = :navDate AND fund_code = :fundCode
              AND published_at IS NOT NULL
          ) THEN true ELSE false END
          """,
      nativeQuery = true)
  boolean existsPublishedByNavDateAndFundCode(
      @Param("navDate") LocalDate navDate, @Param("fundCode") String fundCode);

  @Transactional
  @Modifying(flushAutomatically = true)
  @Query(
      "delete from NavReportRow r where r.navDate = :navDate and r.fundCode = :fundCode"
          + " and r.publishedAt is null")
  void deleteUnpublishedByNavDateAndFundCode(
      @Param("navDate") LocalDate navDate, @Param("fundCode") String fundCode);

  @Transactional
  default void replaceByNavDateAndFundCode(
      LocalDate navDate, String fundCode, List<NavReportRow> rows) {
    findTheDatesRowsForUpdate(fundCode, navDate);
    deleteUnpublishedByNavDateAndFundCode(navDate, fundCode);
    saveAll(rows);
  }

  default List<NavReportRow> findTheDatesRowsForUpdateAfterAReplacementInProgress(
      String fundCode, LocalDate navDate) {
    findTheDatesRowsForUpdate(fundCode, navDate);
    return findTheDatesRowsForUpdate(fundCode, navDate);
  }

  @Lock(PESSIMISTIC_WRITE)
  @Query(
      "SELECT row FROM NavReportRow row WHERE row.fundCode = :fundCode AND row.navDate = :navDate"
          + " ORDER BY row.id")
  List<NavReportRow> findTheDatesRowsForUpdate(
      @Param("fundCode") String fundCode, @Param("navDate") LocalDate navDate);

  @Transactional
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      value =
          "UPDATE nav_report SET published_at = CURRENT_TIMESTAMP"
              + " WHERE calculation_id = :calculationId AND published_at IS NULL",
      nativeQuery = true)
  void markAsPublished(@Param("calculationId") UUID calculationId);

  List<NavReportRow> findByFundCodeAndNavDateOrderById(String fundCode, LocalDate navDate);

  @Query(
      value =
          """
          SELECT * FROM nav_report
          WHERE fund_code = :fundCode AND nav_date = :navDate
            AND account_type = 'UNITS'
            AND published_at IS NULL
          ORDER BY id DESC LIMIT 1
          """,
      nativeQuery = true)
  Optional<NavReportRow> findLatestUnsentUnitsRow(
      @Param("fundCode") String fundCode, @Param("navDate") LocalDate navDate);

  @Query(
      value =
          """
          SELECT * FROM nav_report
          WHERE fund_code = :fundCode AND nav_date < :navDate
            AND account_type = 'NAV'
            AND published_at IS NOT NULL
          ORDER BY nav_date DESC, published_at DESC, id DESC LIMIT 1
          """,
      nativeQuery = true)
  Optional<NavReportRow> findLatestSentNavRowBefore(
      @Param("fundCode") String fundCode, @Param("navDate") LocalDate navDate);

  @Query(
      value =
          """
          SELECT COALESCE(SUM(nr.market_value), 0)
          FROM nav_report nr
          WHERE nr.fund_code = :fundCode AND nr.nav_date = :navDate
            AND nr.account_type = :accountType
            AND nr.calculation_id = (
              SELECT calculation_id FROM nav_report
              WHERE nav_date = :navDate AND fund_code = :fundCode
                AND published_at IS NOT NULL
              ORDER BY published_at DESC, id DESC LIMIT 1
            )
          """,
      nativeQuery = true)
  BigDecimal sumPublishedMarketValueByAccountType(
      @Param("fundCode") String fundCode,
      @Param("navDate") LocalDate navDate,
      @Param("accountType") String accountType);

  @Query(
      value =
          """
          SELECT COALESCE(SUM(nr.market_value), 0)
          FROM nav_report nr
          WHERE nr.fund_code = :fundCode AND nr.nav_date = :navDate
            AND nr.account_type IN (:accountTypes)
            AND nr.calculation_id = (
              SELECT calculation_id FROM nav_report
              WHERE nav_date = :navDate AND fund_code = :fundCode
                AND published_at IS NOT NULL
              ORDER BY published_at DESC, id DESC LIMIT 1
            )
          """,
      nativeQuery = true)
  BigDecimal sumPublishedCalculationMarketValueByAccountTypes(
      @Param("fundCode") String fundCode,
      @Param("navDate") LocalDate navDate,
      @Param("accountTypes") List<String> accountTypes);

  @Query(
      value =
          """
          SELECT SUM(nr.market_value)
          FROM nav_report nr
          WHERE nr.fund_code = :fundCode AND nr.nav_date = :navDate
            AND nr.account_type IN (:accountTypes)
            AND nr.calculation_id = (
              SELECT calculation_id FROM nav_report
              WHERE nav_date = :navDate AND fund_code = :fundCode
              ORDER BY id DESC LIMIT 1
            )
          """,
      nativeQuery = true)
  Optional<BigDecimal> sumLatestCalculationMarketValueByAccountTypes(
      @Param("fundCode") String fundCode,
      @Param("navDate") LocalDate navDate,
      @Param("accountTypes") List<String> accountTypes);

  Optional<NavReportRow> findFirstByFundCodeAndNavDateOrderByIdDesc(
      String fundCode, LocalDate navDate);

  default boolean isReleasedOrReplacedOnceTheDateIsLocked(
      String fundCode, LocalDate navDate, UUID calculationId) {
    findTheDatesRowsForUpdate(fundCode, navDate);
    return existsByCalculationIdAndPublishedAtIsNotNull(calculationId)
        || findLatestCalculationId(fundCode, navDate)
            .filter(latest -> !latest.equals(calculationId))
            .isPresent();
  }

  boolean existsByCalculationIdAndPublishedAtIsNotNull(UUID calculationId);

  boolean existsByFundCodeAndNavDate(String fundCode, LocalDate navDate);

  @Query(
      """
      SELECT DISTINCT new ee.tuleva.onboarding.savings.fund.nav.UnsentNav(row.fundCode, row.navDate)
      FROM NavReportRow row
      WHERE row.navDate >= :from AND row.navDate < :todaysNavDate
        AND NOT EXISTS (
          SELECT 1 FROM NavReportRow sent
          WHERE sent.fundCode = row.fundCode
            AND sent.navDate = row.navDate
            AND sent.publishedAt IS NOT NULL)
      ORDER BY row.fundCode, row.navDate
      """)
  List<UnsentNav> findNavsSebDoesNotHaveBetween(
      @Param("from") LocalDate from, @Param("todaysNavDate") LocalDate todaysNavDate);

  default boolean isOvertakenOnceTheDateIsLocked(
      String fundCode, LocalDate navDate, UUID calculationId) {
    findTheDatesRowsForUpdate(fundCode, navDate);
    return existsPublishedByNavDateAndFundCode(navDate, fundCode)
        || findLatestCalculationId(fundCode, navDate)
            .filter(latest -> !latest.equals(calculationId))
            .isPresent();
  }

  default boolean isHeldForReview(String fundCode, LocalDate navDate) {
    return !existsPublishedByNavDateAndFundCode(navDate, fundCode)
        && findLatestUnsentUnitsRow(fundCode, navDate).isPresent();
  }

  default Optional<UUID> findLatestCalculationId(String fundCode, LocalDate navDate) {
    return findFirstByFundCodeAndNavDateOrderByIdDesc(fundCode, navDate)
        .map(NavReportRow::getCalculationId);
  }

  Optional<NavReportRow>
      findFirstByFundCodeAndNavDateAndPublishedAtIsNotNullOrderByPublishedAtDescIdDesc(
          String fundCode, LocalDate navDate);

  @Query(
      """
      SELECT DISTINCT row.navDate FROM NavReportRow row
      WHERE row.fundCode = :fundCode
        AND row.navDate BETWEEN :from AND :to
        AND row.publishedAt IS NOT NULL
      ORDER BY row.navDate
      """)
  List<LocalDate> findPublishedNavDatesBetween(
      @Param("fundCode") String fundCode, @Param("from") LocalDate from, @Param("to") LocalDate to);

  @Query(
      """
      SELECT new ee.tuleva.onboarding.savings.fund.nav.NavAccountLine(
        row.accountType, row.accountName, row.accountId, row.quantity, row.marketPrice, row.marketValue,
        row.priceDate)
      FROM NavReportRow row
      WHERE row.fundCode = :fundCode AND row.navDate = :navDate
        AND row.calculationId = :calculationId
      """)
  List<NavAccountLine> findLinesByCalculationId(
      @Param("fundCode") String fundCode,
      @Param("navDate") LocalDate navDate,
      @Param("calculationId") UUID calculationId);

  @Query(
      """
      SELECT MAX(row.createdAt) FROM NavReportRow row
      WHERE row.fundCode = :fundCode AND row.navDate = :navDate
        AND row.calculationId = :calculationId
      """)
  Optional<Instant> findLastWrittenAtByCalculationId(
      @Param("fundCode") String fundCode,
      @Param("navDate") LocalDate navDate,
      @Param("calculationId") UUID calculationId);
}
