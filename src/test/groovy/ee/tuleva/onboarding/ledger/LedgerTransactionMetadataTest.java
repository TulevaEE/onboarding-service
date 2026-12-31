package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.ledger.LedgerParty.PartyType.PERSON;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.ADJUSTMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.INCOMING_PAYMENTS_CLEARING;
import static ee.tuleva.onboarding.ledger.UserAccount.CASH;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.ledger.LedgerTransactionService.LedgerEntryDto;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import(LedgerJpaTestConfiguration.class)
class LedgerTransactionMetadataTest {

  @Autowired private LedgerService ledgerService;
  @Autowired private LedgerTransactionRepository ledgerTransactionRepository;
  @Autowired private LedgerAccountRepository ledgerAccountRepository;
  @Autowired private LedgerPartyRepository ledgerPartyRepository;
  @Autowired private LedgerTransactionService ledgerTransactionService;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private Clock clock;
  @Autowired private TestEntityManager entityManager;

  @AfterEach
  void cleanup() {
    ledgerTransactionRepository.deleteAll();
    ledgerAccountRepository.deleteAll();
    ledgerPartyRepository.deleteAll();
  }

  @Test
  void metadata_serializesLocalDateAsIsoString() {
    var transaction = createAdjustment(dateAndDecimalMetadata());

    String rawJson =
        jdbcClient
            .sql("SELECT CAST(metadata AS VARCHAR) FROM ledger.transaction WHERE id = :id")
            .param("id", transaction.getId())
            .query(String.class)
            .single();

    assertThat(rawJson).contains("\"2026-03-07\"");
    assertThat(rawJson).doesNotContain("[2026,3,7]");
    assertThat(rawJson).contains("1000000");
    assertThat(rawJson).doesNotContain("1E+");
  }

  @Test
  void metadata_readsBackDecimalsAsWritten() {
    var transaction = createAdjustment(Map.of("navPerUnit", new BigDecimal("100.00")));
    entityManager.flush();
    entityManager.clear();

    assertThat(entityManager.find(LedgerTransaction.class, transaction.getId()).getMetadata())
        .containsEntry("navPerUnit", new BigDecimal("100.00"));
  }

  @Test
  void transactionWhoseMetadataOnlyReadsBackAsOtherTypesIsNotRewrittenOnALaterFlush() {
    createAdjustment(dateAndDecimalMetadata());
    entityManager.flush();

    assertThat(updatesOnFlush()).isZero();
  }

  private long updatesOnFlush() {
    var statistics =
        entityManager
            .getEntityManager()
            .getEntityManagerFactory()
            .unwrap(SessionFactory.class)
            .getStatistics();
    var wasEnabled = statistics.isStatisticsEnabled();
    statistics.clear();
    statistics.setStatisticsEnabled(true);
    try {
      entityManager.flush();
      return statistics.getEntityUpdateCount();
    } finally {
      statistics.setStatisticsEnabled(wasEnabled);
    }
  }

  private LedgerTransaction createAdjustment(Map<String, Object> metadata) {
    var user = sampleUser().build();
    var cashAccount = ledgerService.getPartyAccount(user.getPersonalCode(), PERSON, CASH);
    var systemAccount = ledgerService.getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100);
    return ledgerTransactionService.createTransaction(
        ADJUSTMENT,
        Instant.now(clock),
        UUID.randomUUID(),
        metadata,
        new LedgerEntryDto(systemAccount, new BigDecimal("100.00")),
        new LedgerEntryDto(cashAccount, new BigDecimal("-100.00")));
  }

  private static Map<String, Object> dateAndDecimalMetadata() {
    return Map.of(
        "accrualDate", LocalDate.of(2026, 3, 7),
        "someInstant", Instant.parse("2026-03-07T10:00:00Z"),
        "someString", "hello",
        "amount", new BigDecimal("1000000.00").stripTrailingZeros());
  }
}
