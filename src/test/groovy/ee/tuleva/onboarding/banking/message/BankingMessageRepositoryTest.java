package ee.tuleva.onboarding.banking.message;

import static ee.tuleva.onboarding.banking.BankType.SEB;
import static ee.tuleva.onboarding.banking.BankType.SWEDBANK;
import static ee.tuleva.onboarding.banking.message.BankMessageType.HISTORIC_STATEMENT;
import static ee.tuleva.onboarding.banking.message.BankMessageType.INTRA_DAY_REPORT;
import static ee.tuleva.onboarding.banking.message.BankingMessageRepositoryTest.Outcome.FAILED;
import static ee.tuleva.onboarding.banking.message.BankingMessageRepositoryTest.Outcome.PROCESSED;
import static ee.tuleva.onboarding.banking.message.BankingMessageRepositoryTest.Outcome.PROCESSED_AND_FAILED;
import static ee.tuleva.onboarding.banking.message.BankingMessageRepositoryTest.Outcome.UNPROCESSED;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.banking.BankType;
import ee.tuleva.onboarding.banking.statement.StatementPeriod;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
class BankingMessageRepositoryTest {

  private static final String IBAN = "EE001234567890123456";
  private static final String OTHER_IBAN = "EE001234567890123457";
  private static final Instant PROCESSED_AT = Instant.parse("2026-09-14T01:00:33Z");

  @Autowired BankingMessageRepository repository;
  @Autowired JdbcClient jdbcClient;

  @Test
  void
      findStatements_returnsHistoricStatementsOfTheAccountOverlappingTheRangeWithProcessingState() {
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-07", "2026-09-09"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-08", "2026-09-10"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-11", "2026-09-11"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-13", "2026-09-13"), null);
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-14", "2026-09-16"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-15", "2026-09-17"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, OTHER_IBAN, period("2026-09-12", "2026-09-12"), PROCESSED_AT);
    save(SEB, INTRA_DAY_REPORT, IBAN, period("2026-09-12", "2026-09-12"), PROCESSED_AT);
    save(SWEDBANK, HISTORIC_STATEMENT, IBAN, period("2026-09-12", "2026-09-12"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, null, null);

    var statements =
        repository.findStatements(
            SEB, HISTORIC_STATEMENT, IBAN, LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 14));

    assertThat(statements)
        .containsExactlyInAnyOrder(
            new StoredStatement(LocalDate.of(2026, 9, 8), LocalDate.of(2026, 9, 10), PROCESSED_AT),
            new StoredStatement(LocalDate.of(2026, 9, 11), LocalDate.of(2026, 9, 11), PROCESSED_AT),
            new StoredStatement(LocalDate.of(2026, 9, 13), LocalDate.of(2026, 9, 13), null),
            new StoredStatement(
                LocalDate.of(2026, 9, 14), LocalDate.of(2026, 9, 16), PROCESSED_AT));
  }

  @Test
  void findEarliestStatementDate_returnsTheStartOfTheOldestHistoricStatementOfTheAccount() {
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-11", "2026-09-13"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-09", "2026-09-09"), null);
    save(SEB, INTRA_DAY_REPORT, IBAN, period("2026-09-01", "2026-09-01"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, OTHER_IBAN, period("2026-09-02", "2026-09-02"), PROCESSED_AT);
    save(SEB, HISTORIC_STATEMENT, IBAN, null, null);

    assertThat(repository.findEarliestStatementDate(SEB, HISTORIC_STATEMENT, IBAN))
        .contains(LocalDate.of(2026, 9, 9));
  }

  @Test
  void findEarliestStatementDate_isEmptyWhenTheAccountHasNoStatementWithAPeriod() {
    save(SEB, HISTORIC_STATEMENT, IBAN, null, null);

    assertThat(repository.findEarliestStatementDate(SEB, HISTORIC_STATEMENT, IBAN)).isEmpty();
  }

  @Test
  void latestProcessedStatement_isTheLastOneTheMatcherHasSeenForTheAccount() {
    var fourPm = store(IBAN, INTRA_DAY_REPORT, "2026-09-23", "2026-09-23T13:00:05Z", PROCESSED);
    store(IBAN, INTRA_DAY_REPORT, "2026-09-23", "2026-09-23T12:30:05Z", PROCESSED);
    store(IBAN, INTRA_DAY_REPORT, null, "2026-09-23T13:30:05Z", UNPROCESSED);
    store(IBAN, INTRA_DAY_REPORT, "2026-09-23", "2026-09-23T13:35:05Z", FAILED);
    store(OTHER_IBAN, INTRA_DAY_REPORT, "2026-09-23", "2026-09-23T13:40:05Z", PROCESSED);

    assertThat(repository.findLatestProcessedStatement(IBAN))
        .hasValueSatisfying(message -> assertThat(message.getId()).isEqualTo(fourPm));
  }

  @Test
  void latestProcessedStatement_isTodaysReportRatherThanACatchUpOfEarlierDaysFetchedAfterIt() {
    var today = store(IBAN, INTRA_DAY_REPORT, "2026-09-23", "2026-09-23T13:00:05Z", PROCESSED);
    store(IBAN, HISTORIC_STATEMENT, "2026-09-22", "2026-09-23T13:05:05Z", PROCESSED);

    assertThat(repository.findLatestProcessedStatement(IBAN))
        .hasValueSatisfying(message -> assertThat(message.getId()).isEqualTo(today));
  }

  @Test
  void latestProcessedStatementEndingOn_isTheLastStatementOfTheAccountThatClosesThatDay() {
    store(IBAN, HISTORIC_STATEMENT, "2026-09-22", "2026-09-23T01:00:33Z", PROCESSED);
    var refetched =
        store(IBAN, HISTORIC_STATEMENT, "2026-09-22", "2026-09-23T03:00:33Z", PROCESSED);
    store(IBAN, HISTORIC_STATEMENT, "2026-09-22", "2026-09-23T04:00:33Z", UNPROCESSED);
    store(IBAN, HISTORIC_STATEMENT, "2026-09-22", "2026-09-23T05:00:33Z", FAILED);
    store(IBAN, INTRA_DAY_REPORT, "2026-09-22", "2026-09-23T06:00:33Z", PROCESSED);
    store(IBAN, HISTORIC_STATEMENT, "2026-09-23", "2026-09-24T01:00:33Z", PROCESSED);
    store(OTHER_IBAN, HISTORIC_STATEMENT, "2026-09-22", "2026-09-23T07:00:33Z", PROCESSED);
    save(SWEDBANK, HISTORIC_STATEMENT, IBAN, period("2026-09-22", "2026-09-22"), PROCESSED_AT);

    assertThat(
            repository.findLatestProcessedStatementEndingOn(SEB, IBAN, LocalDate.of(2026, 9, 22)))
        .hasValueSatisfying(message -> assertThat(message.getId()).isEqualTo(refetched));
  }

  @Test
  void unprocessedCurrentDayReports_areTheDaysReportsOfTheAccountThatFailedOrWaitLatestFirst() {
    var failedUndated = store(IBAN, INTRA_DAY_REPORT, null, "2026-11-20T08:00:00Z", FAILED);
    var waiting = store(IBAN, INTRA_DAY_REPORT, null, "2026-11-20T09:00:00Z", UNPROCESSED);
    var failedAfterItsDayWasRead =
        store(IBAN, INTRA_DAY_REPORT, "2026-11-20", "2026-11-20T07:00:00Z", FAILED);
    var failedAfterBeingMarkedProcessed =
        store(IBAN, INTRA_DAY_REPORT, "2026-11-20", "2026-11-20T06:00:00Z", PROCESSED_AND_FAILED);
    var failedJustAfterMidnightInTallinn =
        store(IBAN, INTRA_DAY_REPORT, null, "2026-11-19T22:10:00Z", FAILED);
    store(IBAN, INTRA_DAY_REPORT, "2026-11-20", "2026-11-20T10:00:00Z", PROCESSED);
    store(OTHER_IBAN, INTRA_DAY_REPORT, null, "2026-11-20T10:05:00Z", FAILED);
    store(IBAN, HISTORIC_STATEMENT, "2026-11-19", "2026-11-20T10:10:00Z", FAILED);
    store(IBAN, INTRA_DAY_REPORT, null, "2026-11-19T21:50:00Z", FAILED);
    store(IBAN, INTRA_DAY_REPORT, null, "2026-11-20T22:00:00Z", FAILED);
    store(IBAN, INTRA_DAY_REPORT, "2026-11-19", "2026-11-20T10:15:00Z", FAILED);

    assertThat(
            repository.findUnprocessedCurrentDayReportsLatestFirst(
                SEB,
                IBAN,
                LocalDate.of(2026, 11, 20),
                Instant.parse("2026-11-19T22:00:00Z"),
                Instant.parse("2026-11-20T22:00:00Z")))
        .extracting(BankingMessage::getId)
        .containsExactly(
            waiting,
            failedUndated,
            failedAfterItsDayWasRead,
            failedAfterBeingMarkedProcessed,
            failedJustAfterMidnightInTallinn);
  }

  @Test
  void unprocessedCurrentDayReports_countAFailedMessageOfUnknownAccountOrTypeForEveryAccount() {
    var unknownAccount = store(null, INTRA_DAY_REPORT, null, null, "2026-11-20T08:00:00Z", FAILED);
    var unknownAccountAndType = storeUntyped("2026-11-20T09:00:00Z", FAILED);
    storeUntyped("2026-11-19T09:00:00Z", FAILED);

    assertThat(
            repository.findUnprocessedCurrentDayReportsLatestFirst(
                SEB,
                OTHER_IBAN,
                LocalDate.of(2026, 11, 20),
                Instant.parse("2026-11-19T22:00:00Z"),
                Instant.parse("2026-11-20T22:00:00Z")))
        .extracting(BankingMessage::getId)
        .containsExactly(unknownAccountAndType, unknownAccount);
  }

  @Test
  void latestProcessedStatementEndingOn_countsAStatementCoveringSeveralDaysForItsLastDayOnly() {
    save(SEB, HISTORIC_STATEMENT, IBAN, period("2026-09-21", "2026-09-22"), PROCESSED_AT);

    assertThat(
            repository.findLatestProcessedStatementEndingOn(SEB, IBAN, LocalDate.of(2026, 9, 22)))
        .isPresent();
    assertThat(
            repository.findLatestProcessedStatementEndingOn(SEB, IBAN, LocalDate.of(2026, 9, 21)))
        .isEmpty();
  }

  @Test
  void
      latestProcessedStatementCoveringAndClosingAfter_isTheLastCatchUpThatCoversTheDayAndClosesLater() {
    store(IBAN, "2026-09-20", "2026-09-22", "2026-09-23T01:00:33Z", PROCESSED);
    var refetched = store(IBAN, "2026-09-20", "2026-09-22", "2026-09-23T03:00:33Z", PROCESSED);
    store(IBAN, "2026-09-20", "2026-09-22", "2026-09-23T04:00:33Z", UNPROCESSED);
    store(IBAN, "2026-09-20", "2026-09-22", "2026-09-23T05:00:33Z", FAILED);
    store(IBAN, "2026-09-21", "2026-09-21", "2026-09-23T06:00:33Z", PROCESSED);
    store(OTHER_IBAN, "2026-09-20", "2026-09-22", "2026-09-23T07:00:33Z", PROCESSED);

    assertThat(
            repository.findLatestProcessedStatementCoveringAndClosingAfter(
                SEB, IBAN, LocalDate.of(2026, 9, 21)))
        .hasValueSatisfying(message -> assertThat(message.getId()).isEqualTo(refetched));
    assertThat(
            repository.findLatestProcessedStatementCoveringAndClosingAfter(
                SEB, IBAN, LocalDate.of(2026, 9, 22)))
        .isEmpty();
    assertThat(
            repository.findLatestProcessedStatementCoveringAndClosingAfter(
                SEB, IBAN, LocalDate.of(2026, 9, 19)))
        .isEmpty();
  }

  @Test
  void latestProcessedStatement_isAbsentUntilOneHasBeenProcessed() {
    store(IBAN, INTRA_DAY_REPORT, null, "2026-09-23T13:00:05Z", UNPROCESSED);

    assertThat(repository.findLatestProcessedStatement(IBAN)).isEmpty();
  }

  @Test
  void findIdsOfProcessedMessages_includesAMessageStoredBeforeItsTypeWasRecorded() {
    var untyped = storeUntyped("2026-08-19T01:00:00Z", PROCESSED);
    var typed = store(IBAN, HISTORIC_STATEMENT, "2026-09-16", "2026-09-17T01:00:00Z", PROCESSED);
    storeUntyped("2026-08-20T01:00:00Z", UNPROCESSED);
    storeUntyped("2026-08-21T01:00:00Z", FAILED);
    store(IBAN, HISTORIC_STATEMENT, "2026-09-17", "2026-09-18T01:00:00Z", UNPROCESSED);

    assertThat(repository.findIdsOfProcessedMessages()).containsExactly(untyped, typed);
  }

  enum Outcome {
    PROCESSED,
    UNPROCESSED,
    FAILED,
    PROCESSED_AND_FAILED;

    boolean processed() {
      return this == PROCESSED || this == PROCESSED_AND_FAILED;
    }

    boolean failed() {
      return this == FAILED || this == PROCESSED_AND_FAILED;
    }
  }

  private UUID store(
      String iban,
      BankMessageType messageType,
      @Nullable String statementDate,
      String receivedAt,
      Outcome outcome) {
    return store(iban, messageType, statementDate, statementDate, receivedAt, outcome);
  }

  private UUID store(
      String iban, String statementFrom, String statementTo, String receivedAt, Outcome outcome) {
    return store(iban, HISTORIC_STATEMENT, statementFrom, statementTo, receivedAt, outcome);
  }

  private UUID storeUntyped(String receivedAt, Outcome outcome) {
    return store(null, null, null, null, receivedAt, outcome);
  }

  private UUID store(
      @Nullable String iban,
      @Nullable BankMessageType messageType,
      @Nullable String statementFrom,
      @Nullable String statementTo,
      String receivedAt,
      Outcome outcome) {
    var id = UUID.randomUUID();
    var received = Timestamp.from(Instant.parse(receivedAt));
    jdbcClient
        .sql(
            """
            insert into banking_message (id, bank_type, request_id, tracking_id, raw_response,
              timezone, message_type, account_iban, statement_from, statement_to, processed_at,
              failed_at, received_at)
            values (:id, 'SEB', 'request', 'tracking', '<Document/>', 'Europe/Tallinn',
              :messageType, :iban, :statementFrom, :statementTo, :processedAt, :failedAt,
              :receivedAt)
            """)
        .param("id", id)
        .param("messageType", messageType == null ? null : messageType.name())
        .param("iban", iban)
        .param("statementFrom", statementFrom == null ? null : LocalDate.parse(statementFrom))
        .param("statementTo", statementTo == null ? null : LocalDate.parse(statementTo))
        .param("processedAt", outcome.processed() ? received : null)
        .param("failedAt", outcome.failed() ? received : null)
        .param("receivedAt", received)
        .update();
    return id;
  }

  private void save(
      BankType bankType,
      BankMessageType messageType,
      String iban,
      @Nullable StatementPeriod period,
      @Nullable Instant processedAt) {
    var id = UUID.randomUUID().toString();
    repository.save(
        BankingMessage.builder()
            .bankType(bankType)
            .messageType(messageType)
            .accountIban(iban)
            .statementFrom(period == null ? null : period.from())
            .statementTo(period == null ? null : period.to())
            .processedAt(processedAt)
            .requestId(id)
            .trackingId(id)
            .rawResponse("<Document/>")
            .timezone("Europe/Tallinn")
            .build());
  }

  private static StatementPeriod period(String from, String to) {
    return new StatementPeriod(LocalDate.parse(from), LocalDate.parse(to));
  }
}
