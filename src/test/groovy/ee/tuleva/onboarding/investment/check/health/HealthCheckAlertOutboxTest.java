package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

@ExtendWith(MockitoExtension.class)
class HealthCheckAlertOutboxTest {

  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 10, 30);
  private static final Instant FOUND_AT = Instant.parse("2026-10-31T07:00:00Z");
  private static final String MESSAGE =
      "Import warning: SEB 2026-10-30 — TUV100 not imported\nFunds: TUV100 not in the report";

  @Mock HealthCheckAlertRepository alertRepository;

  HealthCheckAlertOutbox outbox;

  @BeforeEach
  void setUp() {
    outbox = new HealthCheckAlertOutbox(alertRepository, Clock.fixed(FOUND_AT, UTC));
  }

  @Test
  void raisingAnAlertSavesItWithTheTimeItsStateWasFound() {
    outbox.raise(SEB, REPORT_DATE, MESSAGE);

    then(alertRepository).should().recordNotPosted(SEB, REPORT_DATE, MESSAGE, FOUND_AT);
  }

  @Test
  void locksTheTransitionsOfOtherImportsUntilThisTransactionEnds() {
    outbox.lockTransitionsUntilCommit();

    then(alertRepository).should().lockTransitionsUntilCommit();
  }

  @Test
  void anAlertThatCannotBeSavedIsNotPostedInsteadButFailsSoItsTransactionRollsBack() {
    given(alertRepository.recordNotPosted(SEB, REPORT_DATE, MESSAGE, FOUND_AT))
        .willThrow(new DataAccessResourceFailureException("database down"));

    assertThatThrownBy(() -> outbox.raise(SEB, REPORT_DATE, MESSAGE))
        .isInstanceOf(DataAccessResourceFailureException.class);
  }
}
