package ee.tuleva.onboarding.investment.kid;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

record DisclosedCost(
    int horizonYears,
    BigDecimal totalCostsEur,
    BigDecimal annualCostImpact,
    @Nullable BigDecimal returnPerYearBeforeCosts,
    @Nullable BigDecimal returnPerYearAfterCosts) {}
