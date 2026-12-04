package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.StoredTransactionCost.Kind.ACTUAL_PERIOD;
import static ee.tuleva.onboarding.investment.kid.StoredTransactionCost.Kind.KID_FIGURE;

import com.fasterxml.jackson.annotation.JsonProperty;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

record StoredTransactionCost(
    long id,
    TulevaFund fund,
    PeriodTransactionCost period,
    @Nullable KidTransactionCostFigure kidFigure,
    List<TradeCost> trades,
    Instant calculatedAt) {

  StoredTransactionCost {
    trades = List.copyOf(trades);
  }

  @JsonProperty
  Kind kind() {
    return kidFigure == null ? ACTUAL_PERIOD : KID_FIGURE;
  }

  enum Kind {
    ACTUAL_PERIOD,
    KID_FIGURE
  }
}
