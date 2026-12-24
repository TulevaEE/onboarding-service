package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.event.JobLockLostException;

class SettlementFromBankLockLostException extends JobLockLostException {

  SettlementFromBankLockLostException(Long nextOrderId) {
    super(
        "Settling from the bank lost the reconciliation lock, stopped before the next order:"
            + " nextOrderId="
            + nextOrderId
            + ", lock="
            + SebReconciliationLock.NAME);
  }
}
