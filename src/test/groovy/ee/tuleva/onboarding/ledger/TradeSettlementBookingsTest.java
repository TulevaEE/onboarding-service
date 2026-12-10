package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.OWN_ACCOUNT_TRANSFER;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.TRADE_SETTLEMENT;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.BROKER_REFERENCE;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.INSTRUMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INCOMING_PAYMENTS_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.SECURITIES_CUSTODY;
import static ee.tuleva.onboarding.ledger.SystemAccount.TRADE_CASH_SETTLEMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.TRADE_UNIT_SETTLEMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.ledger.LedgerTransactionService.LedgerEntryDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(LedgerJpaTestConfiguration.class)
class TradeSettlementBookingsTest {

  private static final String EJAP = "LU1291102447";
  private static final LocalDate MAY_28 = LocalDate.of(2026, 5, 28);

  @Autowired FundBankLedger fundBankLedger;
  @Autowired TradeSettlementBookings tradeSettlementBookings;
  @Autowired LedgerTransactionService ledgerTransactionService;
  @Autowired LedgerAccountService ledgerAccountService;

  @Test
  void bookedSince_givesEachTradeItsSebReferenceIsinBookingDateCashAndUnits() {
    UUID externalReference = randomUUID();
    bookTrade(
        "DLA0553690", new BigDecimal("-209025.86"), LocalDate.of(2026, 5, 28), externalReference);

    assertThat(tradeSettlementBookings.bookedSince(LocalDate.of(2026, 5, 1)))
        .singleElement()
        .satisfies(
            booking -> {
              assertThat(booking.brokerReference()).isEqualTo("DLA0553690");
              assertThat(booking.isin()).isEqualTo(EJAP);
              assertThat(booking.bookingDate()).isEqualTo(LocalDate.of(2026, 5, 28));
              assertThat(booking.cashAmount()).isEqualByComparingTo("-209025.86");
              assertThat(booking.units()).isEqualByComparingTo("11704");
              assertThat(booking.externalReference()).isEqualTo(externalReference);
              assertThat(booking.fund()).isEqualTo(TKF100);
            });
  }

  @Test
  void bookedSince_leavesOutTradesBookedBeforeTheDayAndBookingsOfOtherKinds() {
    bookTrade("DLA0553690", new BigDecimal("-209025.86"), LocalDate.of(2026, 4, 30), randomUUID());
    bookTrade("DLA0553685", new BigDecimal("-995377.50"), LocalDate.of(2026, 5, 1), randomUUID());
    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TKF100,
        new BigDecimal("-5.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        LocalDate.of(2026, 5, 2),
        "Teenustasu");

    assertThat(tradeSettlementBookings.bookedSince(LocalDate.of(2026, 5, 1)))
        .extracting(TradeSettlementBooking::brokerReference)
        .containsExactly("DLA0553685");
  }

  @Test
  void bookedSince_aTradeBookedWithoutACashLeg_hasNoCashAmountRatherThanZero() {
    LedgerAccount unitSettlement = instrumentAccount(TRADE_UNIT_SETTLEMENT);
    LedgerAccount custody = instrumentAccount(SECURITIES_CUSTODY);
    ledgerTransactionService.createTransaction(
        TRADE_SETTLEMENT,
        LocalDate.of(2026, 5, 28).atStartOfDay(ZoneId.of("Europe/Tallinn")).toInstant(),
        randomUUID(),
        Map.of(BROKER_REFERENCE.getKey(), "DLA0553690", INSTRUMENT.getKey(), EJAP),
        new LedgerEntryDto(unitSettlement, new BigDecimal("-11704.00000")),
        new LedgerEntryDto(custody, new BigDecimal("11704.00000")));

    assertThat(tradeSettlementBookings.bookedSince(LocalDate.of(2026, 5, 1)))
        .singleElement()
        .satisfies(booking -> assertThat(booking.cashAmount()).isNull());
  }

  @Test
  void bookedSince_aSale_givesTheUnitsThatLeftCustodyAsNegative() {
    bookTrade(
        "DLA0553690",
        new BigDecimal("209025.86"),
        new BigDecimal("-12345678.912"),
        LocalDate.of(2026, 5, 28),
        randomUUID());

    assertThat(tradeSettlementBookings.bookedSince(LocalDate.of(2026, 5, 1)))
        .singleElement()
        .satisfies(booking -> assertThat(booking.units()).isEqualByComparingTo("-12345678.912"));
  }

  @Test
  void bookedSince_aTradeBookedWithoutUnitLegs_hasNoUnitsRatherThanZero() {
    LedgerAccount cashClearing =
        ledgerAccountService.createSystemAccount(
            FUND_INVESTMENT_CASH_CLEARING.getAccountName(TKF100),
            FUND_INVESTMENT_CASH_CLEARING.getAccountType(),
            FUND_INVESTMENT_CASH_CLEARING.getAssetType());
    LedgerAccount tradeCash = instrumentAccount(TRADE_CASH_SETTLEMENT);
    ledgerTransactionService.createTransaction(
        TRADE_SETTLEMENT,
        LocalDate.of(2026, 5, 28).atStartOfDay(ZoneId.of("Europe/Tallinn")).toInstant(),
        randomUUID(),
        Map.of(BROKER_REFERENCE.getKey(), "DLA0553690", INSTRUMENT.getKey(), EJAP),
        new LedgerEntryDto(cashClearing, new BigDecimal("-209025.86")),
        new LedgerEntryDto(tradeCash, new BigDecimal("209025.86")));

    assertThat(tradeSettlementBookings.bookedSince(LocalDate.of(2026, 5, 1)))
        .singleElement()
        .satisfies(booking -> assertThat(booking.units()).isNull());
  }

  @Test
  void unclassifiedCreditsFor_areTheInvestmentAccountsCreditsStillInSuspenseOnThoseDays() {
    UUID credit = parkInSuspense("150000.00", FUND_INVESTMENT_CASH_CLEARING, MAY_28);
    parkInSuspense("-20000.00", FUND_INVESTMENT_CASH_CLEARING, MAY_28);
    parkInSuspense("30000.00", INCOMING_PAYMENTS_CLEARING, MAY_28);
    parkInSuspense("40000.00", FUND_INVESTMENT_CASH_CLEARING, MAY_28.minusDays(2));
    parkInSuspense("45000.00", FUND_INVESTMENT_CASH_CLEARING, MAY_28.plusDays(1));
    UUID reclassified = parkInSuspense("50000.00", FUND_INVESTMENT_CASH_CLEARING, MAY_28);
    fundBankLedger.reclassifySuspenseEntry(
        TKF100, new BigDecimal("50000.00"), reclassified, OWN_ACCOUNT_TRANSFER, MAY_28);

    assertThat(tradeSettlementBookings.unclassifiedCreditsFor(TKF100, MAY_28.minusDays(1), MAY_28))
        .singleElement()
        .satisfies(
            booking -> {
              assertThat(booking.externalReference()).isEqualTo(credit);
              assertThat(booking.fund()).isEqualTo(TKF100);
              assertThat(booking.bookingDate()).isEqualTo(MAY_28);
              assertThat(booking.cashAmount()).isEqualByComparingTo("150000.00");
              assertThat(booking.brokerReference()).isNull();
              assertThat(booking.isin()).isNull();
            });
  }

  private UUID parkInSuspense(String amount, SystemAccount clearingAccount, LocalDate day) {
    UUID externalReference = randomUUID();
    fundBankLedger.recordUnclassifiedBankEntry(
        TKF100,
        new BigDecimal(amount),
        externalReference,
        clearingAccount,
        day,
        new UnclassifiedEntryDetails(null, null, "unreadable remittance", "TRAD"));
    return externalReference;
  }

  private LedgerAccount instrumentAccount(SystemAccount systemAccount) {
    return ledgerAccountService.createSystemAccount(
        systemAccount.getAccountName(TKF100, EJAP),
        systemAccount.getAccountType(),
        systemAccount.getAssetType());
  }

  private void bookTrade(
      String brokerReference, BigDecimal cash, LocalDate bookingDate, UUID externalReference) {
    bookTrade(brokerReference, cash, new BigDecimal("11704.00000"), bookingDate, externalReference);
  }

  private void bookTrade(
      String brokerReference,
      BigDecimal cash,
      BigDecimal units,
      LocalDate bookingDate,
      UUID externalReference) {
    fundBankLedger.recordTradeSettlement(
        TKF100,
        cash,
        units,
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        new TradeSettlementDetails(
            brokerReference,
            EJAP,
            "EJAP",
            "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
            new BigDecimal("17.864")),
        bookingDate);
  }
}
