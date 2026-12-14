package ee.tuleva.onboarding.banking.statement;

import static ee.tuleva.onboarding.banking.iso20022.camt052.CreditDebitCode.CRDT;
import static java.time.temporal.ChronoUnit.MICROS;

import ee.tuleva.onboarding.banking.iso20022.camt052.EntryStatus2Code;
import ee.tuleva.onboarding.banking.iso20022.camt052.ReportEntry2;
import ee.tuleva.onboarding.banking.iso20022.camt053.CreditDebitCode;
import ee.tuleva.onboarding.banking.iso20022.camt053.DateAndDateTimeChoice;
import jakarta.annotation.Nullable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

public record BankStatementEntry(
    @Nullable CounterPartyDetails details,
    BigDecimal amount,
    String currencyCode,
    TransactionType transactionType,
    String remittanceInformation,
    String externalId,
    @Nullable String endToEndId,
    @Nullable String subFamilyCode,
    @Nullable Instant receivedBefore,
    boolean booked,
    ReversalIndicator reversalIndicator) {

  public enum ReversalIndicator {
    ORIGINAL,
    REVERSAL;

    static ReversalIndicator of(@Nullable Boolean rvslInd) {
      return Boolean.TRUE.equals(rvslInd) ? REVERSAL : ORIGINAL;
    }
  }

  public boolean isReversal() {
    return reversalIndicator == ReversalIndicator.REVERSAL;
  }

  @RequiredArgsConstructor
  public static final class CounterPartyDetails {

    @Getter @Nullable private final String name;
    @Getter private final String iban;
    @Nullable private final String idCode;

    public Optional<String> getIdCode() {
      return Optional.ofNullable(idCode);
    }

    @Nullable
    public static CounterPartyDetails from(ReportEntry2 entry) {
      return Camt052CounterPartyMapper.from(entry);
    }

    @Nullable
    static CounterPartyDetails from(
        ee.tuleva.onboarding.banking.iso20022.camt053.ReportEntry2 entry) {
      return Camt053CounterPartyMapper.from(entry);
    }
  }

  static BankStatementEntry from(
      ee.tuleva.onboarding.banking.iso20022.camt053.ReportEntry2 entry, ZoneId timezone) {
    var counterPartyDetails = CounterPartyDetails.from(entry);
    var creditOrDebit = entry.getCdtDbtInd();
    var creditDebitCoefficient =
        creditOrDebit == CreditDebitCode.CRDT ? BigDecimal.ONE : new BigDecimal("-1.0");
    var entryAmount = entry.getAmt().getValue().multiply(creditDebitCoefficient);

    var currencyCode = entry.getAmt().getCcy();

    var transactionType =
        creditOrDebit == CreditDebitCode.CRDT ? TransactionType.CREDIT : TransactionType.DEBIT;

    var remittanceInformation = extractRemittanceInformation(entry);

    var externalId = Optional.ofNullable(entry.getNtryRef()).orElseGet(entry::getAcctSvcrRef);

    var entryDetails = Require.exactlyOne(entry.getNtryDtls(), "entry details");
    var transactionDetails = Require.exactlyOne(entryDetails.getTxDtls(), "transaction details");
    var endToEndId =
        Optional.ofNullable(transactionDetails.getRefs())
            .map(
                ee.tuleva.onboarding.banking.iso20022.camt053.TransactionReferences2::getEndToEndId)
            .orElse(null);

    var subFamilyCode = extractSubFamilyCode(entry);

    var receivedBefore = extractReceivedBefore(entry.getBookgDt(), timezone);

    return new BankStatementEntry(
        counterPartyDetails,
        entryAmount,
        currencyCode,
        transactionType,
        remittanceInformation,
        externalId,
        endToEndId,
        subFamilyCode,
        receivedBefore,
        entry.getSts() == ee.tuleva.onboarding.banking.iso20022.camt053.EntryStatus2Code.BOOK,
        ReversalIndicator.of(entry.isRvslInd()));
  }

  @Nullable
  static Instant extractReceivedBefore(
      @Nullable DateAndDateTimeChoice bookingDate, ZoneId timezone) {
    return Optional.ofNullable(bookingDate)
        .map(DateAndDateTimeChoice::getDt)
        .map(date -> date.atTime(LocalTime.MAX).atZone(timezone).toInstant().truncatedTo(MICROS))
        .orElse(null);
  }

  @Nullable
  private static String extractSubFamilyCode(
      ee.tuleva.onboarding.banking.iso20022.camt053.ReportEntry2 entry) {
    return Optional.ofNullable(entry.getBkTxCd())
        .map(ee.tuleva.onboarding.banking.iso20022.camt053.BankTransactionCodeStructure4::getDomn)
        .map(ee.tuleva.onboarding.banking.iso20022.camt053.BankTransactionCodeStructure5::getFmly)
        .map(
            ee.tuleva.onboarding.banking.iso20022.camt053.BankTransactionCodeStructure6
                ::getSubFmlyCd)
        .orElse(null);
  }

  static BankStatementEntry from(ReportEntry2 entry, Instant receivedBefore) {
    var counterPartyDetails = CounterPartyDetails.from(entry);
    var creditOrDebit = entry.getCdtDbtInd();
    var creditDebitCoefficient = creditOrDebit == CRDT ? BigDecimal.ONE : new BigDecimal("-1.0");
    var entryAmount = entry.getAmt().getValue().multiply(creditDebitCoefficient);

    var currencyCode = entry.getAmt().getCcy();

    var transactionType = creditOrDebit == CRDT ? TransactionType.CREDIT : TransactionType.DEBIT;

    var remittanceInformation = extractRemittanceInformation(entry);

    var externalId = Optional.ofNullable(entry.getNtryRef()).orElseGet(entry::getAcctSvcrRef);

    var entryDetails = Require.exactlyOne(entry.getNtryDtls(), "entry details");
    var transactionDetails = Require.exactlyOne(entryDetails.getTxDtls(), "transaction details");
    var endToEndId =
        Optional.ofNullable(transactionDetails.getRefs())
            .map(
                ee.tuleva.onboarding.banking.iso20022.camt052.TransactionReferences2::getEndToEndId)
            .orElse(null);

    var subFamilyCode = extractSubFamilyCode(entry);

    return new BankStatementEntry(
        counterPartyDetails,
        entryAmount,
        currencyCode,
        transactionType,
        remittanceInformation,
        externalId,
        endToEndId,
        subFamilyCode,
        receivedBefore,
        entry.getSts() == EntryStatus2Code.BOOK,
        ReversalIndicator.of(entry.isRvslInd()));
  }

  @Nullable
  private static String extractSubFamilyCode(ReportEntry2 entry) {
    return Optional.ofNullable(entry.getBkTxCd())
        .map(ee.tuleva.onboarding.banking.iso20022.camt052.BankTransactionCodeStructure4::getDomn)
        .map(ee.tuleva.onboarding.banking.iso20022.camt052.BankTransactionCodeStructure5::getFmly)
        .map(
            ee.tuleva.onboarding.banking.iso20022.camt052.BankTransactionCodeStructure6
                ::getSubFmlyCd)
        .orElse(null);
  }

  private static String extractRemittanceInformation(ReportEntry2 entry) {
    var unstructured =
        entry.getNtryDtls().stream()
            .flatMap(ntryDtl -> ntryDtl.getTxDtls().stream())
            .flatMap(
                txDtl ->
                    Optional.ofNullable(txDtl.getRmtInf())
                        .map(rmtInf -> rmtInf.getUstrd().stream())
                        .orElse(Stream.empty()))
            .filter(value -> value != null && !value.isBlank())
            .toList();

    if (!unstructured.isEmpty()) {
      return Require.exactlyOne(unstructured, "remittance information");
    }

    var structured =
        entry.getNtryDtls().stream()
            .flatMap(ntryDtl -> ntryDtl.getTxDtls().stream())
            .flatMap(
                txDtl ->
                    Optional.ofNullable(txDtl.getRmtInf())
                        .map(rmtInf -> rmtInf.getStrd().stream())
                        .orElse(Stream.empty()))
            .flatMap(BankStatementEntry::extractStructuredRemittance052)
            .filter(value -> value != null && !value.isBlank())
            .toList();

    return Require.exactlyOne(structured, "remittance information");
  }

  private static Stream<String> extractStructuredRemittance052(
      ee.tuleva.onboarding.banking.iso20022.camt052.StructuredRemittanceInformation7 strd) {
    return Stream.concat(
        Optional.ofNullable(strd.getCdtrRefInf())
            .map(
                ee.tuleva.onboarding.banking.iso20022.camt052.CreditorReferenceInformation2::getRef)
            .stream(),
        strd.getAddtlRmtInf().stream());
  }

  private static String extractRemittanceInformation(
      ee.tuleva.onboarding.banking.iso20022.camt053.ReportEntry2 entry) {
    var unstructured =
        entry.getNtryDtls().stream()
            .flatMap(ntryDtl -> ntryDtl.getTxDtls().stream())
            .flatMap(
                txDtl ->
                    Optional.ofNullable(txDtl.getRmtInf())
                        .map(rmtInf -> rmtInf.getUstrd().stream())
                        .orElse(Stream.empty()))
            .filter(value -> value != null && !value.isBlank())
            .toList();

    if (!unstructured.isEmpty()) {
      return Require.exactlyOne(unstructured, "remittance information");
    }

    var structured =
        entry.getNtryDtls().stream()
            .flatMap(ntryDtl -> ntryDtl.getTxDtls().stream())
            .flatMap(
                txDtl ->
                    Optional.ofNullable(txDtl.getRmtInf())
                        .map(rmtInf -> rmtInf.getStrd().stream())
                        .orElse(Stream.empty()))
            .flatMap(BankStatementEntry::extractStructuredRemittance053)
            .filter(value -> value != null && !value.isBlank())
            .toList();

    return Require.exactlyOne(structured, "remittance information");
  }

  private static Stream<String> extractStructuredRemittance053(
      ee.tuleva.onboarding.banking.iso20022.camt053.StructuredRemittanceInformation7 strd) {
    return Stream.concat(
        Optional.ofNullable(strd.getCdtrRefInf())
            .map(
                ee.tuleva.onboarding.banking.iso20022.camt053.CreditorReferenceInformation2::getRef)
            .stream(),
        strd.getAddtlRmtInf().stream());
  }
}
