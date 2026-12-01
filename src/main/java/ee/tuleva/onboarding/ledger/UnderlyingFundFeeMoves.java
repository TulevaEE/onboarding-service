package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerAccount.AssetType.EUR;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.MANAGEMENT_FEE_PAYMENT;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.UNCLASSIFIED_BANK_ENTRY;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.DESCRIPTION;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.OPERATION_TYPE;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.ledger.LedgerTransactionService.LedgerEntryDto;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UnderlyingFundFeeMoves {

  private final LedgerTransactionService transactionService;
  private final LedgerService ledgerService;
  private final JdbcClient jdbcClient;

  public List<BookedManagementFeePayment> findManagementFeePayments(TulevaFund fund) {
    return transactionService
        .findReferencedByTransactionTypeAndAccountName(
            MANAGEMENT_FEE_PAYMENT, SystemAccount.MANAGEMENT_FEE.getAccountName(fund))
        .stream()
        .map(payment -> booked(fund, payment))
        .sorted(comparing(BookedManagementFeePayment::transactionDate))
        .collect(
            toMap(
                BookedManagementFeePayment::externalReference,
                identity(),
                (firstBooking, laterBooking) -> firstBooking,
                LinkedHashMap::new))
        .values()
        .stream()
        .toList();
  }

  public boolean isOffTheManagementFee(BookedManagementFeePayment payment) {
    return payment.amount().signum() <= 0 || isMoved(payment.externalReference());
  }

  @Transactional
  public Optional<LedgerTransaction> move(BookedManagementFeePayment payment) {
    lockUntilCommit(payment.externalReference());
    return transactionService
        .findByExternalReferenceAndTransactionType(
            payment.externalReference(), UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT)
        .or(() -> moveWhatIsLeftOnTheManagementFee(payment));
  }

  private boolean isMoved(UUID externalReference) {
    return transactionService.existsByExternalReferenceAndTransactionType(
        externalReference, UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT);
  }

  private void lockUntilCommit(UUID externalReference) {
    jdbcClient
        .sql("SELECT pg_advisory_xact_lock(:key)")
        .param(
            "key",
            externalReference.getMostSignificantBits()
                ^ externalReference.getLeastSignificantBits())
        .query((rs, rowNum) -> 0)
        .optional();
  }

  private Optional<LedgerTransaction> moveWhatIsLeftOnTheManagementFee(
      BookedManagementFeePayment payment) {
    var left = leftOnTheManagementFee(payment.fund(), payment.externalReference());
    return left.signum() > 0 ? Optional.of(bookMove(payment, left)) : Optional.empty();
  }

  private LedgerTransaction bookMove(BookedManagementFeePayment payment, BigDecimal amount) {
    var bankDescription =
        requireNonNull(
            payment.bankDescription(),
            "Management fee payment without a bank description: externalReference=%s"
                .formatted(payment.externalReference()));
    return transactionService.createTransaction(
        UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT,
        payment.transactionDate(),
        payment.externalReference(),
        Map.of(
            OPERATION_TYPE.getKey(),
            UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT.name(),
            DESCRIPTION.getKey(),
            "Moved from the management fee: " + bankDescription),
        new LedgerEntryDto(
            ledgerService.getSystemAccount(
                SystemAccount.UNDERLYING_FUND_MANAGEMENT_FEE, payment.fund()),
            amount),
        new LedgerEntryDto(
            ledgerService.getSystemAccount(SystemAccount.MANAGEMENT_FEE, payment.fund()),
            amount.negate()));
  }

  private BookedManagementFeePayment booked(TulevaFund fund, LedgerTransaction payment) {
    var externalReference = requireNonNull(payment.getExternalReference());
    return new BookedManagementFeePayment(
        fund,
        externalReference,
        payment.getTransactionDate(),
        leftOnTheManagementFee(fund, externalReference),
        bankDescription(payment, externalReference));
  }

  private BigDecimal leftOnTheManagementFee(TulevaFund fund, UUID externalReference) {
    return LedgerTransaction.normalizeScale(
        transactionService.sumByExternalReferenceAndAccountName(
            externalReference, SystemAccount.MANAGEMENT_FEE.getAccountName(fund)),
        EUR);
  }

  private @Nullable String bankDescription(LedgerTransaction payment, UUID externalReference) {
    var bankEntry =
        transactionService
            .findByExternalReferenceAndTransactionType(externalReference, UNCLASSIFIED_BANK_ENTRY)
            .orElse(payment);
    return (String) bankEntry.getMetadata().get(DESCRIPTION.getKey());
  }
}
