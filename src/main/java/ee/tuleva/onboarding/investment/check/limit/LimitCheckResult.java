package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.OK;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record LimitCheckResult(
    TulevaFund fund,
    LocalDate checkDate,
    List<PositionBreach> positionBreaches,
    @Nullable ReserveBreach reserveBreach,
    @Nullable FreeCashBreach freeCashBreach) {

  List<PositionBreach> heldWithoutALimitRow() {
    return positionBreaches.stream().filter(PositionBreach::isHeldWithoutALimitRow).toList();
  }

  public boolean hasBreaches() {
    return positionBreaches.stream().anyMatch(b -> b.severity() != OK)
        || (reserveBreach != null && reserveBreach.severity() != OK);
  }
}
