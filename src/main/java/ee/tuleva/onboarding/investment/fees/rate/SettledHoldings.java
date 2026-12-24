package ee.tuleva.onboarding.investment.fees.rate;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

public interface SettledHoldings {

  Optional<ValuedHoldings> valuedOn(Set<String> isins, LocalDate day);
}
