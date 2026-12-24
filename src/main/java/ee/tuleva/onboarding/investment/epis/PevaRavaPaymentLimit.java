package ee.tuleva.onboarding.investment.epis;

import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.toUnmodifiableMap;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.util.Map;

public record PevaRavaPaymentLimit(
    BigDecimal executionDayOutflow, BigDecimal nextDayOutflow, BigDecimal limit) {

  public static PevaRavaPaymentLimit from(PevaRavaFlows flows) {
    return new PevaRavaPaymentLimit(
        flows.pikEur().add(ZERO.max(flows.switchingNetEur().negate())),
        flows.ravaEur(),
        flows.paymentLimit());
  }

  public static Map<TulevaFund, PevaRavaPaymentLimit> perFund(
      Map<TulevaFund, PevaRavaFlows> flowsPerFund) {
    return flowsPerFund.entrySet().stream()
        .collect(toUnmodifiableMap(Map.Entry::getKey, entry -> from(entry.getValue())));
  }
}
