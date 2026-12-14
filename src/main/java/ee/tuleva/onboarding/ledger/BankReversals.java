package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.BANK_ADJUSTMENT;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.BANK_FEE;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.INTEREST_RECEIVED;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.DESCRIPTION;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.OPERATION_TYPE;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.REVERSAL_OF;
import static java.time.temporal.ChronoUnit.MICROS;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType;
import ee.tuleva.onboarding.ledger.LedgerTransactionService.LedgerEntryDto;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@NullMarked
@RequiredArgsConstructor
public class BankReversals {

  private static final Set<TransactionType> CHARGES_INTEREST_AND_ADJUSTMENTS_THE_BANK_REVERSES =
      Set.of(BANK_FEE, INTEREST_RECEIVED, BANK_ADJUSTMENT);
  private static final String SEB_REVERSAL_TEXT_SUFFIX = " tagastus";
  private static final Duration ORIGINAL_FOUND_BY_ITS_TEXT_WITHIN = Duration.ofDays(92);
  private static final Duration ORIGINAL_FOUND_BY_ITS_AMOUNT_ALONE_WITHIN = Duration.ofDays(5);
  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private final LedgerTransactionRepository ledgerTransactionRepository;
  private final LedgerTransactionService ledgerTransactionService;
  private final LedgerAccountService ledgerAccountService;
  private final Clock clock;

  @Transactional
  public LedgerTransaction recordReversal(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    var bankAccount = systemAccount(clearingAccount, fund);
    var bookedAt = transactionDate(bookingDate);
    return originalChargeOf(bankAccount, amount, bookedAt, description)
        .map(
            original ->
                ledgerTransactionService.createTransaction(
                    original.getTransaction().getTransactionType(),
                    bookedAt,
                    externalReference,
                    reversing(original.getTransaction(), description),
                    new LedgerEntryDto(original.getAccount(), amount.negate()),
                    new LedgerEntryDto(bankAccount, amount)))
        .orElseGet(
            () -> {
              log.warn(
                  "Reversal without its original entry in the ledger: fund={}, amount={},"
                      + " externalRef={}, description={}",
                  fund,
                  amount,
                  externalReference,
                  description);
              return ledgerTransactionService.createTransaction(
                  BANK_ADJUSTMENT,
                  bookedAt,
                  externalReference,
                  Map.of(
                      OPERATION_TYPE.getKey(),
                      BANK_ADJUSTMENT.name(),
                      DESCRIPTION.getKey(),
                      description),
                  new LedgerEntryDto(
                      systemAccount(SystemAccount.UNPAIRED_BANK_REVERSAL, fund), amount.negate()),
                  new LedgerEntryDto(bankAccount, amount));
            });
  }

  private LedgerAccount systemAccount(SystemAccount systemAccount, TulevaFund fund) {
    return ledgerAccountService
        .findSystemAccount(systemAccount, fund)
        .orElseGet(() -> ledgerAccountService.createSystemAccount(systemAccount, fund));
  }

  private Instant transactionDate(LocalDate bookingDate) {
    Instant now = Instant.now(clock);
    if (now.atZone(ESTONIAN_ZONE).toLocalDate().equals(bookingDate)) {
      return now;
    }
    return bookingDate.atTime(LocalTime.MAX).atZone(ESTONIAN_ZONE).toInstant().truncatedTo(MICROS);
  }

  private Optional<LedgerEntry> originalChargeOf(
      LedgerAccount bankAccount, BigDecimal reversedAmount, Instant reversedAt, String text) {
    var nearby =
        ledgerTransactionRepository.findAllOfTypesTouchingAccountSince(
            CHARGES_INTEREST_AND_ADJUSTMENTS_THE_BANK_REVERSES,
            Objects.requireNonNull(bankAccount.getId()),
            reversedAt.minus(ORIGINAL_FOUND_BY_ITS_TEXT_WITHIN));
    var candidates = unreversedOriginals(nearby, bankAccount, reversedAmount, reversedAt);
    var originalText = textOfTheReversedEntry(text);
    return candidates.stream()
        .filter(original -> originalText.equals(original.getMetadata().get(DESCRIPTION.getKey())))
        .findFirst()
        .or(
            () ->
                candidates.stream()
                    .filter(
                        original ->
                            !original
                                .getTransactionDate()
                                .isBefore(
                                    reversedAt.minus(ORIGINAL_FOUND_BY_ITS_AMOUNT_ALONE_WITHIN)))
                    .findFirst())
        .map(original -> chargeLegOf(original, bankAccount));
  }

  private static Map<String, Object> reversing(LedgerTransaction original, String description) {
    return Map.of(
        OPERATION_TYPE.getKey(),
        original.getTransactionType().name(),
        DESCRIPTION.getKey(),
        description,
        REVERSAL_OF.getKey(),
        original.getId().toString());
  }

  private static List<LedgerTransaction> unreversedOriginals(
      List<LedgerTransaction> nearby,
      LedgerAccount bankAccount,
      BigDecimal reversedAmount,
      Instant reversedAt) {
    var alreadyReversed =
        nearby.stream()
            .map(transaction -> transaction.getMetadata().get(REVERSAL_OF.getKey()))
            .filter(Objects::nonNull)
            .map(String::valueOf)
            .collect(toSet());
    return nearby.stream()
        .filter(transaction -> !transaction.getMetadata().containsKey(REVERSAL_OF.getKey()))
        .filter(transaction -> !alreadyReversed.contains(transaction.getId().toString()))
        .filter(transaction -> !transaction.getTransactionDate().isAfter(reversedAt))
        .filter(
            transaction ->
                bankLegOf(transaction, bankAccount).getAmount().compareTo(reversedAmount.negate())
                    == 0)
        .sorted(comparing(LedgerTransaction::getTransactionDate).reversed())
        .toList();
  }

  private static String textOfTheReversedEntry(String reversalText) {
    return reversalText.endsWith(SEB_REVERSAL_TEXT_SUFFIX)
        ? reversalText.substring(0, reversalText.length() - SEB_REVERSAL_TEXT_SUFFIX.length())
        : reversalText;
  }

  private static LedgerEntry bankLegOf(LedgerTransaction transaction, LedgerAccount bankAccount) {
    return transaction.getEntries().stream()
        .filter(entry -> isOn(entry, bankAccount))
        .findFirst()
        .orElseThrow();
  }

  private static LedgerEntry chargeLegOf(LedgerTransaction transaction, LedgerAccount bankAccount) {
    return transaction.getEntries().stream()
        .filter(entry -> !isOn(entry, bankAccount))
        .findFirst()
        .orElseThrow();
  }

  private static boolean isOn(LedgerEntry entry, LedgerAccount account) {
    return Objects.equals(entry.getAccount().getId(), account.getId());
  }
}
