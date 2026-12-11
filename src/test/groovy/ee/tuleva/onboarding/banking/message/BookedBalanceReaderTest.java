package ee.tuleva.onboarding.banking.message;

import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.BankType.SEB;
import static ee.tuleva.onboarding.banking.message.BankMessageType.HISTORIC_STATEMENT;
import static ee.tuleva.onboarding.banking.message.BankMessageType.INTRA_DAY_REPORT;
import static ee.tuleva.onboarding.banking.statement.BankStatementBalance.StatementBalanceType.INTERIM_BOOKED;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.CurrentDayReport.Booked;
import ee.tuleva.onboarding.banking.CurrentDayReport.Missing;
import ee.tuleva.onboarding.banking.CurrentDayReport.NotYetProcessed;
import ee.tuleva.onboarding.banking.CurrentDayReport.Unreadable;
import ee.tuleva.onboarding.banking.statement.BankStatement;
import ee.tuleva.onboarding.banking.statement.BankStatement.BankStatementType;
import ee.tuleva.onboarding.banking.statement.BankStatementAccount;
import ee.tuleva.onboarding.banking.statement.BankStatementBalance;
import ee.tuleva.onboarding.banking.statement.BankStatementExtractor;
import ee.tuleva.onboarding.banking.statement.StatementPeriod;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BookedBalanceReaderTest {

  private static final String IBAN = "EE111111111111111111";
  private static final BankAccount ACCOUNT =
      new BankAccount(IBAN, FUND_INVESTMENT_EUR, TUK75, "client");
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
  private static final Instant START_OF_TODAY_IN_TALLINN = Instant.parse("2026-11-19T22:00:00Z");
  private static final Instant START_OF_TOMORROW_IN_TALLINN = Instant.parse("2026-11-20T22:00:00Z");
  private static final Instant NINE_IN_TALLINN = Instant.parse("2026-11-20T07:00:00Z");
  private static final Instant TEN_IN_TALLINN = Instant.parse("2026-11-20T08:00:00Z");

  @Mock BankingMessageRepository repository;
  @Mock BankStatementExtractor extractor;
  @InjectMocks BookedBalanceReader reader;

  private final BankingMessage processedAtNine = processed(NINE_IN_TALLINN);

  @Test
  void aReportOfTheDayThatFailedAfterTheLatestProcessedOneMakesTheBalanceUnreadable() {
    givenProcessed(processedAtNine);
    givenUnprocessed(failed(TEN_IN_TALLINN));

    assertThat(reader.currentDayReport(ACCOUNT, TODAY)).isEqualTo(new Unreadable());
  }

  @Test
  void aReportOfTheDayStillWaitingAfterTheLatestProcessedOneIsNotYetProcessed() {
    givenProcessed(processedAtNine);
    givenUnprocessed(waiting(TEN_IN_TALLINN), failed(NINE_IN_TALLINN.minusSeconds(60)));

    assertThat(reader.currentDayReport(ACCOUNT, TODAY)).isEqualTo(new NotYetProcessed());
  }

  @Test
  void theNewestReportAfterTheLatestProcessedOneDecidesWhenOneFailedAndAnotherWaits() {
    givenProcessed(processedAtNine);
    givenUnprocessed(failed(TEN_IN_TALLINN), waiting(TEN_IN_TALLINN.minusSeconds(60)));

    assertThat(reader.currentDayReport(ACCOUNT, TODAY)).isEqualTo(new Unreadable());
  }

  @Test
  void aReportThatFailedBeforeTheLatestProcessedOneLeavesItsBalanceStanding() {
    givenProcessed(processedAtNine);
    givenUnprocessed(failed(NINE_IN_TALLINN.minusSeconds(60)));

    assertThat(reader.currentDayReport(ACCOUNT, TODAY))
        .isEqualTo(new Booked(new BigDecimal("1000.00"), NINE_IN_TALLINN, Set.of(), Set.of()));
  }

  @Test
  void aReportOfTheDayThatFailedWithNoneProcessedIsUnreadableRatherThanMissing() {
    givenUnprocessed(failed(TEN_IN_TALLINN));

    assertThat(reader.currentDayReport(ACCOUNT, TODAY)).isEqualTo(new Unreadable());
  }

  @Test
  void aReportOfTheDayWaitingWithNoneProcessedIsNotYetProcessedRatherThanMissing() {
    givenUnprocessed(waiting(TEN_IN_TALLINN));

    assertThat(reader.currentDayReport(ACCOUNT, TODAY)).isEqualTo(new NotYetProcessed());
  }

  @Test
  void noReportOfTheDayAtAllIsMissing() {
    assertThat(reader.currentDayReport(ACCOUNT, TODAY)).isEqualTo(new Missing());
  }

  @Test
  void hasAProcessedStatementForEveryDayWhenADailyAndACatchUpStatementCoverTheWindowTogether() {
    var friday = LocalDate.of(2026, 11, 13);
    var monday = LocalDate.of(2026, 11, 16);
    given(repository.findStatements(SEB, HISTORIC_STATEMENT, IBAN, friday, monday))
        .willReturn(
            List.of(
                new StoredStatement(friday, friday, NINE_IN_TALLINN),
                new StoredStatement(friday.plusDays(1), monday, NINE_IN_TALLINN)));

    assertThat(reader.hasAProcessedStatementForEveryDay(ACCOUNT, friday, monday)).isTrue();
  }

  @Test
  void lacksAProcessedStatementForEveryDayWhileTheWeekendStatementIsMissingOrUnprocessed() {
    var saturday = LocalDate.of(2026, 11, 14);
    var monday = LocalDate.of(2026, 11, 16);
    given(repository.findStatements(SEB, HISTORIC_STATEMENT, IBAN, saturday, monday))
        .willReturn(
            List.of(
                new StoredStatement(saturday, saturday, null),
                new StoredStatement(monday, monday, NINE_IN_TALLINN)));

    assertThat(reader.hasAProcessedStatementForEveryDay(ACCOUNT, saturday, monday)).isFalse();
  }

  private void givenProcessed(BankingMessage... messages) {
    given(repository.findProcessedCurrentDayReportsLatestFirst(SEB, IBAN, TODAY))
        .willReturn(List.of(messages));
    given(extractor.extractFromIntraDayReport("processed", ZoneId.of("Europe/Tallinn")))
        .willReturn(reportWithBalance("1000.00"));
  }

  private void givenUnprocessed(BankingMessage... messages) {
    given(
            repository.findUnprocessedCurrentDayReportsLatestFirst(
                SEB, IBAN, TODAY, START_OF_TODAY_IN_TALLINN, START_OF_TOMORROW_IN_TALLINN))
        .willReturn(List.of(messages));
  }

  private static BankStatement reportWithBalance(String balance) {
    return new BankStatement(
        BankStatementType.INTRA_DAY_REPORT,
        new BankStatementAccount(IBAN, "Fund", "12345678"),
        List.of(new BankStatementBalance(INTERIM_BOOKED, TODAY, new BigDecimal(balance))),
        List.of(),
        new StatementPeriod(TODAY, TODAY));
  }

  private static BankingMessage processed(Instant receivedAt) {
    return message("processed", receivedAt, receivedAt, null);
  }

  private static BankingMessage failed(Instant receivedAt) {
    return message("failed", receivedAt, null, receivedAt);
  }

  private static BankingMessage waiting(Instant receivedAt) {
    return message("waiting", receivedAt, null, null);
  }

  private static BankingMessage message(
      String rawResponse,
      Instant receivedAt,
      @Nullable Instant processedAt,
      @Nullable Instant failedAt) {
    return BankingMessage.builder()
        .bankType(SEB)
        .messageType(INTRA_DAY_REPORT)
        .accountIban(IBAN)
        .rawResponse(rawResponse)
        .timezone("Europe/Tallinn")
        .receivedAt(receivedAt)
        .processedAt(processedAt)
        .failedAt(failedAt)
        .build();
  }
}
