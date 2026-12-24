package ee.tuleva.onboarding.investment.epis;

import ee.tuleva.onboarding.investment.report.ReportType;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EpisReportUploadRepository extends JpaRepository<EpisReportUpload, Long> {

  Optional<EpisReportUpload> findTopByReportTypeAndDataDateOrderByIdDesc(
      ReportType reportType, LocalDate dataDate);

  Optional<EpisReportUpload> findTopByReportTypeAndDataDateIsNotNullOrderByDataDateDescIdDesc(
      ReportType reportType);

  boolean existsByReportTypeAndDataDate(ReportType reportType, LocalDate dataDate);

  @Query(
      """
      SELECT MAX(u.dataDate) FROM EpisReportUpload u
      WHERE u.reportType = :reportType AND u.dataDate < :date
      """)
  Optional<LocalDate> findLatestDataDateBefore(
      @Param("reportType") ReportType reportType, @Param("date") LocalDate date);

  Optional<EpisReportUpload> findTopByReportTypeAndPaymentMonthStartOrderByIdDesc(
      ReportType reportType, LocalDate paymentMonthStart);

  Optional<EpisReportUpload>
      findTopByReportTypeAndPaymentMonthStartIsNotNullOrderByPaymentMonthStartDescIdDesc(
          ReportType reportType);

  boolean existsByReportTypeAndPaymentMonthStart(
      ReportType reportType, LocalDate paymentMonthStart);
}
