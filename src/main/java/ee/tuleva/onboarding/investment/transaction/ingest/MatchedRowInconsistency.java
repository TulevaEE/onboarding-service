package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.ingest.MatchedRowInconsistency.Evidence.ANOTHER_BOOKING;
import static ee.tuleva.onboarding.investment.transaction.ingest.MatchedRowInconsistency.Evidence.INCOMPLETE_ROW;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_FUND_MISMATCH;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_ISIN_SIDE_MISMATCH;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_MISSING_ISIN;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_MISSING_OUR_REF;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_MISSING_SIDE;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

record MatchedRowInconsistency(String reason, Evidence evidence) {

  enum Evidence {
    ANOTHER_BOOKING,
    INCOMPLETE_ROW
  }

  static Optional<MatchedRowInconsistency> of(
      TransactionOrder order, SebPendingTransactionRow row, @Nullable TulevaFund rowFund) {
    String isin = row.isin();
    if (isin == null || isin.isBlank()) {
      return incomplete(row.ourRef() == null ? REASON_MISSING_OUR_REF : REASON_MISSING_ISIN);
    }
    return anotherBooking(order, row, isin, rowFund).or(() -> missingField(row));
  }

  boolean isAnotherBooking() {
    return evidence == ANOTHER_BOOKING;
  }

  private static Optional<MatchedRowInconsistency> anotherBooking(
      TransactionOrder order,
      SebPendingTransactionRow row,
      String isin,
      @Nullable TulevaFund rowFund) {
    if (!isin.equals(order.getInstrumentIsin()) || namesAnotherSide(order, row)) {
      return Optional.of(new MatchedRowInconsistency(REASON_ISIN_SIDE_MISMATCH, ANOTHER_BOOKING));
    }
    if (rowFund != null && rowFund != order.getFund()) {
      return Optional.of(new MatchedRowInconsistency(REASON_FUND_MISMATCH, ANOTHER_BOOKING));
    }
    return Optional.empty();
  }

  private static Optional<MatchedRowInconsistency> missingField(SebPendingTransactionRow row) {
    if (row.ourRef() == null) {
      return incomplete(REASON_MISSING_OUR_REF);
    }
    if (row.side() == null) {
      return incomplete(REASON_MISSING_SIDE);
    }
    return Optional.empty();
  }

  private static Optional<MatchedRowInconsistency> incomplete(String reason) {
    return Optional.of(new MatchedRowInconsistency(reason, INCOMPLETE_ROW));
  }

  private static boolean namesAnotherSide(TransactionOrder order, SebPendingTransactionRow row) {
    return row.side() != null && row.side() != order.getTransactionType();
  }
}
