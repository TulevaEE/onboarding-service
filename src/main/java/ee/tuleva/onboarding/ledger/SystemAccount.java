package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerAccount.AccountType.*;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AssetType.EUR;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AssetType.FUND_UNIT;
import static ee.tuleva.onboarding.ledger.SystemAccount.Category.*;

import ee.tuleva.onboarding.ledger.LedgerAccount.AccountType;
import ee.tuleva.onboarding.ledger.LedgerAccount.AssetType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum SystemAccount {
  // Payment processing
  INCOMING_PAYMENTS_CLEARING(
      ASSET, EUR, PAYMENT_PROCESSING, "Incoming payments before user attribution"),
  PAYOUTS_CASH_CLEARING(ASSET, EUR, PAYMENT_PROCESSING, "Cash reserved for redemption payouts"),
  BANK_FEE_ACCRUAL(LIABILITY, EUR, PAYMENT_PROCESSING, "Accrued bank transaction fees"),

  // Bank reconciliation
  UNRECONCILED_BANK_RECEIPTS(ASSET, EUR, BANK_RECONCILIATION, "Bank receipts not yet matched"),
  UNRECONCILED_PAYOUT_ACCOUNT_RECEIPTS(
      ASSET, EUR, BANK_RECONCILIATION, "Receipts on the payout account awaiting return"),
  REGISTRAR_CASH_SETTLEMENT(
      LIABILITY,
      EUR,
      BANK_RECONCILIATION,
      "Net cash settled with the pension registrar for issued and redeemed units"),
  UNCLASSIFIED_BANK_ENTRY(
      LIABILITY,
      EUR,
      BANK_RECONCILIATION,
      "Bank entries pending classification - resolved entries net to zero per external reference"),
  OWN_ACCOUNT_TRANSFER(
      LIABILITY,
      EUR,
      BANK_RECONCILIATION,
      "Cash moved between the fund's own bank accounts held outside this ledger"),

  // Fund operations
  FUND_INVESTMENT_CASH_CLEARING(ASSET, EUR, FUND_OPERATIONS, "Fund's SEB current account"),
  FUND_UNITS_OUTSTANDING(LIABILITY, FUND_UNIT, FUND_OPERATIONS, "Total units issued to investors"),
  FUND_UNITS_EQUITY(
      LIABILITY, FUND_UNIT, FUND_OPERATIONS, "Balancing account for fund units outstanding"),

  // NAV calculation - Position data (from SEB)
  SECURITIES_UNITS(ASSET, FUND_UNIT, NAV_CALCULATION, "Securities unit holdings from custodian"),
  SECURITIES_UNITS_EQUITY(
      LIABILITY, FUND_UNIT, NAV_CALCULATION, "Balancing account for securities unit holdings"),
  CASH_POSITION(ASSET, EUR, NAV_CALCULATION, "Cash balance from custodian"),
  TRADE_RECEIVABLES(ASSET, EUR, NAV_CALCULATION, "Trade settlement receivables"),
  TRADE_PAYABLES(LIABILITY, EUR, NAV_CALCULATION, "Trade settlement payables"),

  // NAV calculation - Fee accruals
  MANAGEMENT_FEE_ACCRUAL(LIABILITY, EUR, NAV_CALCULATION, "Accrued management fees"),
  DEPOT_FEE_ACCRUAL(LIABILITY, EUR, NAV_CALCULATION, "Accrued depot fees"),

  // NAV calculation - Equity (balancing account for positions)
  NAV_EQUITY(LIABILITY, EUR, NAV_CALCULATION, "Equity account balancing NAV positions"),

  // NAV calculation - Manual adjustments
  BLACKROCK_ADJUSTMENT(ASSET, EUR, NAV_CALCULATION, "Partner rebates/fees adjustment"),

  // Fund operations - expenses
  MANAGEMENT_FEE(EXPENSE, EUR, FUND_OPERATIONS, "Management fee payments from fund account"),
  MANAGEMENT_FEE_REBATE(INCOME, EUR, FUND_OPERATIONS, "Management fee rebates from fund providers"),
  FORMER_DEPOSITARY_FEE(
      EXPENSE,
      EUR,
      FUND_OPERATIONS,
      "Invoices of the fund's former depositary bank, paid after the move to SEB"),
  UNDERLYING_FUND_MANAGEMENT_FEE(
      EXPENSE,
      EUR,
      FUND_OPERATIONS,
      "Underlying funds' management fees paid to the management company"),

  // Bank operations
  BANK_FEE(EXPENSE, EUR, BANK_RECONCILIATION, "Bank transaction fees"),
  INTEREST_INCOME(INCOME, EUR, BANK_RECONCILIATION, "Interest income from bank accounts"),
  OVERDRAFT_INTEREST(
      EXPENSE,
      EUR,
      BANK_RECONCILIATION,
      "Overdraft interest the bank charged on the fund's accounts"),
  BANK_ADJUSTMENT(EXPENSE, EUR, BANK_RECONCILIATION, "Bank adjustments"),
  UNPAIRED_BANK_REVERSAL(
      EXPENSE,
      EUR,
      BANK_RECONCILIATION,
      "Reversals by the bank whose original entry was not found in the ledger"),

  TRADE_CASH_SETTLEMENT(ASSET, EUR, BANK_RECONCILIATION, "Trade cash settlements"),
  TRADE_UNIT_SETTLEMENT(ASSET, FUND_UNIT, BANK_RECONCILIATION, "Trade unit settlements"),
  SECURITIES_CUSTODY(
      LIABILITY, FUND_UNIT, BANK_RECONCILIATION, "Equity account for balancing unit settlements");

  private final AccountType accountType;
  private final AssetType assetType;
  private final Category category;
  private final String description;

  public String getAccountName(TulevaFund fund) {
    return name() + ":" + fund.name();
  }

  public String getAccountName(TulevaFund fund, String instrument) {
    return name() + ":" + fund.name() + ":" + instrument;
  }

  public boolean owns(String accountName) {
    return accountName.equals(name()) || accountName.startsWith(name() + ":");
  }

  public static SystemAccount fromAccountName(String accountName) {
    return Arrays.stream(values())
        .filter(sa -> sa.owns(accountName))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Unknown system account: " + accountName));
  }

  public enum Category {
    PAYMENT_PROCESSING,
    BANK_RECONCILIATION,
    FUND_OPERATIONS,
    NAV_CALCULATION
  }
}
