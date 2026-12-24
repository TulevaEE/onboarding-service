package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.INTEREST_RECEIVED;

import ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum BankCharge {
  BANK_FEE(SystemAccount.BANK_FEE),
  FORMER_DEPOSITARY_FEE(SystemAccount.FORMER_DEPOSITARY_FEE),
  OVERDRAFT_INTEREST(SystemAccount.OVERDRAFT_INTEREST);

  private final SystemAccount chargeAccount;

  TransactionType bookedAs() {
    return chargeAccount == SystemAccount.OVERDRAFT_INTEREST
        ? INTEREST_RECEIVED
        : TransactionType.BANK_FEE;
  }

  SystemAccount chargeAccount() {
    return chargeAccount;
  }
}
