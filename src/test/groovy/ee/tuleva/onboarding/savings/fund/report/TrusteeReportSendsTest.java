package ee.tuleva.onboarding.savings.fund.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;

@JdbcTest
@Import(TrusteeReportSends.class)
class TrusteeReportSendsTest {

  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 11, 27);

  @Autowired private TrusteeReportSends sends;

  @Test
  void isSentFor_isFalseUntilTheDaysExtractIsRecorded() {
    assertThat(sends.isSentFor(REPORT_DATE)).isFalse();

    sends.record(sent(REPORT_DATE));

    assertThat(sends.isSentFor(REPORT_DATE)).isTrue();
  }

  @Test
  void isSentFor_onlyTheDayWhoseExtractWasRecorded() {
    sends.record(sent(REPORT_DATE.minusDays(1)));

    assertThat(sends.isSentFor(REPORT_DATE)).isFalse();
  }

  @Test
  void record_ofASecondExtractForTheSameDay_isRefusedByTheDatabase() {
    sends.record(sent(REPORT_DATE));

    assertThatThrownBy(() -> sends.record(sent(REPORT_DATE)))
        .isInstanceOf(DuplicateKeyException.class);
  }

  private static TrusteeReportSend sent(LocalDate reportDate) {
    return new TrusteeReportSend(
        reportDate, Instant.parse("2026-11-27T14:15:00Z"), 42, new BigDecimal("1.4066"));
  }
}
