package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.event.JobLockLostException;
import java.time.LocalDate;

class SebReconciliationLockLostException extends JobLockLostException {

  SebReconciliationLockLostException(LocalDate reportDate) {
    super(
        "SEB reconciliation lost its lock, the report is not committed: reportDate="
            + reportDate
            + ", lock="
            + SebReconciliationLock.NAME);
  }
}
