package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.BANK_FEE;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.INTEREST_RECEIVED;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.DESCRIPTION;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.REVERSAL_OF;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReversedBankEntries {

  private static final Set<TransactionType> CHARGES_AND_INTEREST_THE_BANK_REVERSES =
      Set.of(BANK_FEE, INTEREST_RECEIVED);
  private static final String SEB_REVERSAL_TEXT_SUFFIX = " tagastus";
  private static final Duration ORIGINAL_FOUND_BY_ITS_TEXT_WITHIN = Duration.ofDays(92);
  private static final Duration ORIGINAL_FOUND_BY_ITS_AMOUNT_ALONE_WITHIN = Duration.ofDays(5);

  private final LedgerTransactionRepository ledgerTransactionRepository;

  Optional<LedgerEntry> originalChargeOf(
      LedgerAccount bankAccount, BigDecimal reversedAmount, Instant reversedAt, String text) {
    var nearby =
        ledgerTransactionRepository.findAllOfTypesTouchingAccountSince(
            CHARGES_AND_INTEREST_THE_BANK_REVERSES,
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
