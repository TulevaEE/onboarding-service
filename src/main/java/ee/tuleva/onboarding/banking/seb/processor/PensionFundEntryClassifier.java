package ee.tuleva.onboarding.banking.seb.processor;

import ee.tuleva.onboarding.banking.ManagementCompanies;
import ee.tuleva.onboarding.banking.processor.TradeSettlementParser;
import ee.tuleva.onboarding.banking.processor.TradeSettlementParser.TradeSettlementInfo;
import ee.tuleva.onboarding.banking.seb.SebAccountConfiguration;
import ee.tuleva.onboarding.banking.statement.BankStatementEntry;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@RequiredArgsConstructor
public class PensionFundEntryClassifier {

  private static final String REMITTANCE_PHRASE_OF_UNDERLYING_FUND_FEES = "br tasud";

  private static final List<String>
      REMITTANCE_PHRASES_THAT_MAKE_A_MANAGEMENT_COMPANY_CREDIT_A_REBATE =
          List.of("rebate", "kickback", REMITTANCE_PHRASE_OF_UNDERLYING_FUND_FEES);

  private final TradeSettlementParser tradeSettlementParser;
  private final SebAccountConfiguration sebAccountConfiguration;
  private final ManagementCompanies managementCompanies;

  public sealed interface Classification
      permits InterestReceived,
          OverdraftInterest,
          Reversal,
          BankFee,
          FormerDepositaryFee,
          BankAdjustment,
          ManagementFeeRebate,
          UnrecognisedManagementCompanyCredit,
          UnrecognisedManagementCompanyDebit,
          ManagementFeePayment,
          UnderlyingFundManagementFeePayment,
          RegistrarContribution,
          RegistrarPayout,
          OwnAccountTransfer,
          TradeSettlement,
          Unclassified {}

  public record InterestReceived() implements Classification {}

  public record OverdraftInterest() implements Classification {}

  public record Reversal() implements Classification {}

  public record BankFee() implements Classification {}

  public record FormerDepositaryFee() implements Classification {}

  public record BankAdjustment() implements Classification {}

  public record ManagementFeeRebate() implements Classification {}

  public record UnrecognisedManagementCompanyCredit() implements Classification {}

  public record UnrecognisedManagementCompanyDebit() implements Classification {}

  public record ManagementFeePayment() implements Classification {}

  public record UnderlyingFundManagementFeePayment() implements Classification {}

  public record RegistrarContribution() implements Classification {}

  public record RegistrarPayout() implements Classification {}

  public record OwnAccountTransfer() implements Classification {}

  public record TradeSettlement(TradeSettlementInfo trade) implements Classification {}

  public record Unclassified(String reason) implements Classification {}

  public Classification classify(BankStatementEntry entry) {
    var classification = classifyAsBooked(entry);
    return entry.isReversal() && isAChargeOrInterestTheBankReverses(classification)
        ? new Reversal()
        : classification;
  }

  private static boolean isAChargeOrInterestTheBankReverses(Classification classification) {
    return classification instanceof InterestReceived
        || classification instanceof OverdraftInterest
        || classification instanceof BankFee
        || classification instanceof FormerDepositaryFee
        || classification instanceof BankAdjustment;
  }

  private Classification classifyAsBooked(BankStatementEntry entry) {
    var code = entry.subFamilyCode();
    if (code != null) {
      var byCode = classifyByCode(entry, code);
      if (byCode.isPresent()) {
        return byCode.get();
      }
    }
    return classifyByCounterparty(entry, code);
  }

  private Optional<Classification> classifyByCode(BankStatementEntry entry, String code) {
    switch (code) {
      case "INTR" -> {
        return Optional.of(interest(entry));
      }
      case "FEES", "COMM" -> {
        return Optional.of(new BankFee());
      }
      case "TRAD", "SUBS", "REDM" -> {
        return Optional.of(classifyTradeSettlement(entry));
      }
      default -> {}
    }
    if (isAdjustmentWithoutDetails(code, entry)) {
      return Optional.of(new BankAdjustment());
    }
    if (isKickbackBooking(code, entry)) {
      return Optional.of(new ManagementFeeRebate());
    }
    return Optional.empty();
  }

  private static Classification interest(BankStatementEntry entry) {
    return entry.amount().signum() < 0 ? new OverdraftInterest() : new InterestReceived();
  }

  private Classification classifyByCounterparty(BankStatementEntry entry, @Nullable String code) {
    var details = entry.details();
    if (details == null) {
      return new Unclassified("subFamilyCode=" + code);
    }
    if (managementCompanies.isManagementCompany(details.getName())) {
      return entry.amount().signum() < 0
          ? classifyManagementCompanyDebit(entry.remittanceInformation())
          : managementCompanyCredit(entry.remittanceInformation());
    }
    if (sebAccountConfiguration.getRegistrarIbans().contains(details.getIban())) {
      return entry.amount().signum() > 0 ? new RegistrarContribution() : new RegistrarPayout();
    }
    if (sebAccountConfiguration.getOwnAccountIbans().contains(details.getIban())) {
      return new OwnAccountTransfer();
    }
    if (sebAccountConfiguration.getBankFeeIbans().contains(details.getIban())) {
      return new FormerDepositaryFee();
    }
    return new Unclassified("unknown counterparty");
  }

  Classification classifyManagementCompanyDebit(@Nullable String remittanceInformation) {
    if (managementCompanies.isManagementFeeDescription(remittanceInformation)) {
      return new ManagementFeePayment();
    }
    if (isUnderlyingFundManagementFee(remittanceInformation)) {
      return new UnderlyingFundManagementFeePayment();
    }
    return new UnrecognisedManagementCompanyDebit();
  }

  private static boolean isUnderlyingFundManagementFee(@Nullable String remittanceInformation) {
    return remittanceInformation != null
        && comparableWording(remittanceInformation)
            .contains(REMITTANCE_PHRASE_OF_UNDERLYING_FUND_FEES);
  }

  private static Classification managementCompanyCredit(@Nullable String remittanceInformation) {
    if (remittanceInformation == null) {
      return new UnrecognisedManagementCompanyCredit();
    }
    var text = comparableWording(remittanceInformation);
    return REMITTANCE_PHRASES_THAT_MAKE_A_MANAGEMENT_COMPANY_CREDIT_A_REBATE.stream()
            .anyMatch(text::contains)
        ? new ManagementFeeRebate()
        : new UnrecognisedManagementCompanyCredit();
  }

  private Classification classifyTradeSettlement(BankStatementEntry entry) {
    return tradeSettlementParser
        .parse(entry.remittanceInformation())
        .<Classification>map(TradeSettlement::new)
        .orElseGet(() -> new Unclassified("unknown ticker or unreadable remittance"));
  }

  private static boolean isAdjustmentWithoutDetails(String code, BankStatementEntry entry) {
    return ("ADJT".equals(code) || "OTHR".equals(code)) && entry.details() == null;
  }

  private static boolean isKickbackBooking(String code, BankStatementEntry entry) {
    return "BOOK".equals(code)
        && entry.amount().signum() >= 0
        && isKickback(entry.remittanceInformation());
  }

  private static boolean isKickback(@Nullable String remittanceInformation) {
    return remittanceInformation != null
        && comparableWording(remittanceInformation).contains("kickback");
  }

  private static String comparableWording(String remittanceInformation) {
    return remittanceInformation.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
  }
}
