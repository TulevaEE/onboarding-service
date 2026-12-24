package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.TRADE_SETTLEMENT;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.BROKER_REFERENCE;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.INSTRUMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.SECURITIES_CUSTODY;
import static ee.tuleva.onboarding.ledger.SystemAccount.TRADE_CASH_SETTLEMENT;

import ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TradeSettlementBookings {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private final LedgerTransactionRepository transactionRepository;

  @Transactional(readOnly = true)
  public List<TradeSettlementBooking> bookedSince(LocalDate since) {
    return transactionRepository
        .findAllByTransactionTypeAndTransactionDateGreaterThanEqual(
            TRADE_SETTLEMENT, since.atStartOfDay(ESTONIAN_ZONE).toInstant())
        .stream()
        .map(TradeSettlementBookings::booking)
        .toList();
  }

  @Transactional(readOnly = true)
  public List<TradeSettlementBooking> bookedFor(
      TulevaFund fund, LocalDate fromInclusive, LocalDate toInclusive) {
    return transactionRepository
        .findAllByTypeBetweenTouchingAccountsStartingWith(
            TRADE_SETTLEMENT,
            fromInclusive.atStartOfDay(ESTONIAN_ZONE).toInstant(),
            toInclusive.plusDays(1).atStartOfDay(ESTONIAN_ZONE).toInstant(),
            TRADE_CASH_SETTLEMENT.getAccountName(fund) + ":%")
        .stream()
        .map(TradeSettlementBookings::booking)
        .toList();
  }

  @Transactional(readOnly = true)
  public List<TradeSettlementBooking> unclassifiedCreditsFor(
      TulevaFund fund, LocalDate fromInclusive, LocalDate toInclusive) {
    String investmentCash = FUND_INVESTMENT_CASH_CLEARING.getAccountName(fund);
    return transactionRepository
        .findUnresolvedByTransactionTypeAndAccountName(
            TransactionType.UNCLASSIFIED_BANK_ENTRY,
            SystemAccount.UNCLASSIFIED_BANK_ENTRY.getAccountName(fund))
        .stream()
        .map(transaction -> unclassified(fund, transaction, investmentCash))
        .filter(booking -> Objects.requireNonNull(booking.cashAmount()).signum() > 0)
        .filter(booking -> !booking.bookingDate().isBefore(fromInclusive))
        .filter(booking -> !booking.bookingDate().isAfter(toInclusive))
        .toList();
  }

  private static TradeSettlementBooking unclassified(
      TulevaFund fund, LedgerTransaction transaction, String cashAccountName) {
    BigDecimal cash =
        transaction.getEntries().stream()
            .filter(entry -> cashAccountName.equals(entry.getAccount().getName()))
            .map(LedgerEntry::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return new TradeSettlementBooking(
        fund,
        transaction.getExternalReference(),
        null,
        null,
        transaction.getTransactionDate().atZone(ESTONIAN_ZONE).toLocalDate(),
        cash,
        null);
  }

  private static TradeSettlementBooking booking(LedgerTransaction transaction) {
    return new TradeSettlementBooking(
        fund(transaction),
        transaction.getExternalReference(),
        (String) transaction.getMetadata().get(BROKER_REFERENCE.getKey()),
        (String) transaction.getMetadata().get(INSTRUMENT.getKey()),
        transaction.getTransactionDate().atZone(ESTONIAN_ZONE).toLocalDate(),
        cashAmount(transaction),
        units(transaction));
  }

  private static @Nullable BigDecimal units(LedgerTransaction transaction) {
    return transaction.getEntries().stream()
        .filter(TradeSettlementBookings::isCustody)
        .map(LedgerEntry::getAmount)
        .reduce(BigDecimal::add)
        .orElse(null);
  }

  private static @Nullable BigDecimal cashAmount(LedgerTransaction transaction) {
    return transaction.getEntries().stream()
        .filter(TradeSettlementBookings::isTradeCash)
        .map(LedgerEntry::getAmount)
        .reduce(BigDecimal::add)
        .map(BigDecimal::negate)
        .orElse(null);
  }

  private static @Nullable TulevaFund fund(LedgerTransaction transaction) {
    return transaction.getEntries().stream()
        .filter(TradeSettlementBookings::isTradeCash)
        .map(entry -> entry.getAccount().getName())
        .filter(Objects::nonNull)
        .map(accountName -> accountName.split(":"))
        .filter(segments -> segments.length > 1)
        .map(segments -> TulevaFund.valueOf(segments[1]))
        .findFirst()
        .orElse(null);
  }

  private static boolean isTradeCash(LedgerEntry entry) {
    return isOn(entry, TRADE_CASH_SETTLEMENT);
  }

  private static boolean isCustody(LedgerEntry entry) {
    return isOn(entry, SECURITIES_CUSTODY);
  }

  private static boolean isOn(LedgerEntry entry, SystemAccount systemAccount) {
    String accountName = entry.getAccount().getName();
    return accountName != null && systemAccount.owns(accountName);
  }
}
