package ee.tuleva.onboarding.investment.fees.rate;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

sealed interface ProviderGate {

  record NoProviderMinimum() implements ProviderGate {}

  record Reached(ValuedHoldings holdings, @Nullable BigDecimal usdPerEur) implements ProviderGate {}

  record Below(ValuedHoldings holdings, @Nullable BigDecimal usdPerEur) implements ProviderGate {}

  record Unmeasured(String reason) implements ProviderGate {}
}
