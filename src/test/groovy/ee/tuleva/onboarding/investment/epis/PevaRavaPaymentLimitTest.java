package ee.tuleva.onboarding.investment.epis;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PevaRavaPaymentLimitTest {

  @Test
  void switchingOutflow_isPaidWithPikOnTheExecutionDayAndRavaOnTheNextDay() {
    PevaRavaFlows flows = flows(new BigDecimal("-50000"));

    assertThat(PevaRavaPaymentLimit.from(flows))
        .isEqualTo(
            new PevaRavaPaymentLimit(
                new BigDecimal("80000"), new BigDecimal("120000"), new BigDecimal("400000")));
  }

  @Test
  void switchingInflow_addsNothingToTheExecutionDayOutflow() {
    PevaRavaFlows flows = flows(new BigDecimal("80000"));

    assertThat(PevaRavaPaymentLimit.from(flows))
        .isEqualTo(
            new PevaRavaPaymentLimit(
                new BigDecimal("30000"), new BigDecimal("120000"), new BigDecimal("400000")));
  }

  private static PevaRavaFlows flows(BigDecimal switchingNetEur) {
    return new PevaRavaFlows(
        new BigDecimal("30000"),
        switchingNetEur,
        new BigDecimal("120000"),
        new BigDecimal("200000"),
        new BigDecimal("200000"),
        new BigDecimal("400000"),
        new BigDecimal("204000"));
  }
}
