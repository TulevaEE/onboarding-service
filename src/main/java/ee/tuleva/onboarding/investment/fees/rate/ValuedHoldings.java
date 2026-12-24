package ee.tuleva.onboarding.investment.fees.rate;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record ValuedHoldings(BigDecimal valueEur, @Nullable LocalDate navDate) {}
