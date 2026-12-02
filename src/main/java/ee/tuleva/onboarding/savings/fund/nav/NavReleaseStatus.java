package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.savings.fund.nav.NavReleaseState.HELD;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record NavReleaseStatus(
    String fundCode,
    LocalDate navDate,
    UUID calculationId,
    NavReleaseState state,
    BigDecimal navPerUnit,
    BigDecimal aum,
    @Nullable BigDecimal sentNavPerUnit,
    @Nullable BigDecimal publicNavPerUnit,
    @Nullable BigDecimal publicAum) {

  boolean hasTheApprovedValues(NavReleaseApproval approval) {
    return navPerUnit.compareTo(approval.navPerUnit()) == 0 && aum.compareTo(approval.aum()) == 0;
  }

  boolean isAHeldSavingsFundNavWithoutItsPublicNav() {
    return TulevaFund.fromCode(fundCode).isSavingsFund() && state == HELD && !hasItsPublicNav();
  }

  boolean isHeldWithItsPublicNav() {
    return state == HELD && hasItsPublicNav();
  }

  boolean isHeldWithAnotherPublicNav() {
    return state == HELD && hasAnotherPublicNav();
  }

  private boolean hasItsPublicNav() {
    return new SavingsFundPublicNav.PublicNavOfTheDate(publicNavPerUnit, publicAum)
        .matches(navPerUnit, aum);
  }

  private boolean hasAnotherPublicNav() {
    return !new SavingsFundPublicNav.PublicNavOfTheDate(publicNavPerUnit, publicAum).isMissing()
        && !hasItsPublicNav();
  }
}
