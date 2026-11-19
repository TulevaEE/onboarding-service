package ee.tuleva.onboarding.banking.message;

import ee.tuleva.onboarding.banking.BankType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

public interface BankingMessageRepository extends CrudRepository<BankingMessage, UUID> {

  List<BankingMessage> findAllByProcessedAtIsNullAndFailedAtIsNullOrderByReceivedAtAsc();

  @Query(
      """
      select m.id
      from BankingMessage m
      where m.processedAt is not null
        and m.failedAt is null
      order by m.receivedAt
      """)
  List<UUID> findIdsOfProcessedMessages();

  @Query(
      """
      select new ee.tuleva.onboarding.banking.message.StoredStatement(m.statementFrom, m.statementTo, m.processedAt)
      from BankingMessage m
      where m.bankType = :bankType
        and m.messageType = :messageType
        and m.accountIban = :accountIban
        and m.statementFrom <= :to
        and m.statementTo >= :from
      """)
  List<StoredStatement> findStatements(
      BankType bankType,
      BankMessageType messageType,
      String accountIban,
      LocalDate from,
      LocalDate to);

  @Query(
      """
      select m
      from BankingMessage m
      where m.accountIban = :accountIban
        and m.processedAt is not null
        and m.failedAt is null
      order by m.statementTo desc, m.receivedAt desc
      limit 1
      """)
  Optional<BankingMessage> findLatestProcessedStatement(String accountIban);

  @Query(
      """
      select m
      from BankingMessage m
      where m.bankType = :bankType
        and m.accountIban = :accountIban
        and m.messageType = ee.tuleva.onboarding.banking.message.BankMessageType.INTRA_DAY_REPORT
        and m.statementTo = :day
        and m.processedAt is not null
        and m.failedAt is null
      order by m.receivedAt desc
      """)
  List<BankingMessage> findProcessedCurrentDayReportsLatestFirst(
      BankType bankType, String accountIban, LocalDate day);

  @Query(
      """
      select m
      from BankingMessage m
      where m.bankType = :bankType
        and (m.accountIban = :accountIban or m.accountIban is null)
        and (m.messageType = ee.tuleva.onboarding.banking.message.BankMessageType.INTRA_DAY_REPORT
          or m.messageType is null)
        and (m.processedAt is null or m.failedAt is not null)
        and (m.statementTo = :day
          or (m.statementTo is null
            and m.receivedAt >= :receivedFrom
            and m.receivedAt < :receivedBefore))
      order by m.receivedAt desc
      """)
  List<BankingMessage> findUnprocessedCurrentDayReportsLatestFirst(
      BankType bankType,
      String accountIban,
      LocalDate day,
      Instant receivedFrom,
      Instant receivedBefore);

  @Query(
      """
      select m
      from BankingMessage m
      where m.bankType = :bankType
        and m.accountIban = :accountIban
        and m.messageType = ee.tuleva.onboarding.banking.message.BankMessageType.HISTORIC_STATEMENT
        and m.statementTo = :day
        and m.processedAt is not null
        and m.failedAt is null
      order by m.receivedAt desc
      limit 1
      """)
  Optional<BankingMessage> findLatestProcessedStatementEndingOn(
      BankType bankType, String accountIban, LocalDate day);

  @Query(
      """
      select m
      from BankingMessage m
      where m.bankType = :bankType
        and m.accountIban = :accountIban
        and m.messageType = ee.tuleva.onboarding.banking.message.BankMessageType.HISTORIC_STATEMENT
        and m.statementFrom <= :day
        and m.statementTo > :day
        and m.processedAt is not null
        and m.failedAt is null
      order by m.receivedAt desc
      limit 1
      """)
  Optional<BankingMessage> findLatestProcessedStatementCoveringAndClosingAfter(
      BankType bankType, String accountIban, LocalDate day);

  @Query(
      """
      select min(m.statementFrom)
      from BankingMessage m
      where m.bankType = :bankType
        and m.messageType = :messageType
        and m.accountIban = :accountIban
      """)
  Optional<LocalDate> findEarliestStatementDate(
      BankType bankType, BankMessageType messageType, String accountIban);
}
