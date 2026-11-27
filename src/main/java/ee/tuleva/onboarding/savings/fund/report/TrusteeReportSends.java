package ee.tuleva.onboarding.savings.fund.report;

import java.sql.Timestamp;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class TrusteeReportSends {

  private final JdbcClient jdbcClient;

  boolean isSentFor(LocalDate reportDate) {
    return jdbcClient
            .sql("SELECT COUNT(*) FROM trustee_report_sent WHERE report_date = :reportDate")
            .param("reportDate", reportDate)
            .query(Integer.class)
            .single()
        > 0;
  }

  void record(TrusteeReportSend send) {
    jdbcClient
        .sql(
            """
            INSERT INTO trustee_report_sent (report_date, sent_at, row_count, nav)
            VALUES (:reportDate, :sentAt, :rowCount, :nav)
            """)
        .param("reportDate", send.reportDate())
        .param("sentAt", Timestamp.from(send.sentAt()))
        .param("rowCount", send.rowCount())
        .param("nav", send.nav())
        .update();
  }
}
