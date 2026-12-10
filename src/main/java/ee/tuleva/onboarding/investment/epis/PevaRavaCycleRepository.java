package ee.tuleva.onboarding.investment.epis;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PevaRavaCycleRepository extends JpaRepository<PevaRavaCycleEntity, Long> {

  Optional<PevaRavaCycleEntity> findByExecDate(LocalDate execDate);

  @Query(
      """
      SELECT new ee.tuleva.onboarding.investment.epis.PevaRavaCycleReports(
          (SELECT MAX(u.id) FROM EpisReportUpload u
           WHERE u.pevaRavaCycleId = c.id
             AND u.reportType = ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA),
          (SELECT MAX(u.id) FROM EpisReportUpload u
           WHERE u.pevaRavaCycleId = c.id
             AND u.reportType = ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA))
      FROM PevaRavaCycleEntity c
      WHERE c.execDate = :execDate
      """)
  Optional<PevaRavaCycleReports> findReportsByExecDate(@Param("execDate") LocalDate execDate);

  @Query(
      """
      SELECT new ee.tuleva.onboarding.investment.epis.PevaRavaReportUploads(
          (SELECT MAX(r.reportDate) FROM EpisReportUpload u, InvestmentReport r
           WHERE r.id = u.investmentReportId
             AND u.pevaRavaCycleId = c.id
             AND u.reportType = ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA),
          (SELECT MAX(r.reportDate) FROM EpisReportUpload u, InvestmentReport r
           WHERE r.id = u.investmentReportId
             AND u.pevaRavaCycleId = c.id
             AND u.reportType = ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA))
      FROM PevaRavaCycleEntity c
      WHERE c.execDate = :execDate
      """)
  Optional<PevaRavaReportUploads> findUploadsByExecDate(@Param("execDate") LocalDate execDate);

  Optional<PevaRavaCycleEntity> findTopByExecDateGreaterThanEqualOrderByExecDateAsc(LocalDate date);
}
