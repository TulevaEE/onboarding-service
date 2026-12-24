package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.time.LocalDate;

record MisbookedOrderRowEvent(
    TransactionOrder order, SebPendingTransactionRow row, String reason, LocalDate reportDate)
    implements ReconciliationAlert {}
