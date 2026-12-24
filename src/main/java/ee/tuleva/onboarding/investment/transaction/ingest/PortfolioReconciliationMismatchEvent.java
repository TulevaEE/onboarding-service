package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record PortfolioReconciliationMismatchEvent(
    TulevaFund fund,
    LocalDate asOfDate,
    List<MismatchEntry> mismatches,
    CostBasisRefresh costBasisRefresh) {

  public PortfolioReconciliationMismatchEvent {
    mismatches = mismatches == null ? List.of() : List.copyOf(mismatches);
  }

  boolean hasUnexecutedPendingTrades() {
    return mismatches.stream().anyMatch(MismatchEntry::hasUnexecutedPendingTrades);
  }

  public record MismatchEntry(
      String isin,
      @Nullable BigDecimal ourQuantity,
      @Nullable BigDecimal theirQuantity,
      BigDecimal delta,
      BigDecimal unexecutedPendingQuantity) {

    MismatchEntry withUnexecutedPendingQuantity(BigDecimal quantity) {
      return new MismatchEntry(isin, ourQuantity, theirQuantity, delta, quantity);
    }

    BigDecimal unexplainedDelta() {
      return delta.add(unexecutedPendingQuantity);
    }

    boolean hasUnexecutedPendingTrades() {
      return unexecutedPendingQuantity.signum() != 0;
    }
  }
}
