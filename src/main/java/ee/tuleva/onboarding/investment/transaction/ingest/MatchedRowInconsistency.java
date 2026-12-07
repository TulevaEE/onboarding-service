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
    if (namesAnotherInstrumentOrSide(order, row)) {
      return Optional.of(new MatchedRowInconsistency(REASON_ISIN_SIDE_MISMATCH, ANOTHER_BOOKING));
    }
    if (rowFund != null && rowFund != order.getFund()) {
      return Optional.of(new MatchedRowInconsistency(REASON_FUND_MISMATCH, ANOTHER_BOOKING));
    }
    if (row.ourRef() == null) {
      return Optional.of(new MatchedRowInconsistency(REASON_MISSING_OUR_REF, INCOMPLETE_ROW));
    }
    if (row.isin() == null || row.isin().isBlank()) {
      return Optional.of(new MatchedRowInconsistency(REASON_MISSING_ISIN, INCOMPLETE_ROW));
    }
    if (row.side() == null) {
      return Optional.of(new MatchedRowInconsistency(REASON_MISSING_SIDE, INCOMPLETE_ROW));
    }
    return Optional.empty();
  }

  boolean isAnotherBooking() {
    return evidence == ANOTHER_BOOKING;
  }

  private static boolean namesAnotherInstrumentOrSide(
      TransactionOrder order, SebPendingTransactionRow row) {
    String isin = row.isin();
    boolean anotherIsin =
        isin != null && !isin.isBlank() && !isin.equals(order.getInstrumentIsin());
    boolean anotherSide = row.side() != null && row.side() != order.getTransactionType();
    return anotherIsin || anotherSide;
  }
}
