package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.check.tracking.SecuritiesHeld.Holding;
import ee.tuleva.onboarding.investment.position.FundPosition;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SecuritiesHeldTest {

  @Test
  void holdsWhatTheCustodianReportedForEachPosition() {
    var positions =
        List.of(
            position("ISIN_A", new BigDecimal("300000")),
            position(null, new BigDecimal("100")),
            position("ISIN_B", null));

    assertThat(SecuritiesHeld.reportedBy(positions))
        .isEqualTo(
            new SecuritiesHeld(
                List.of(
                    new Holding("ISIN_A", new BigDecimal("300000")),
                    new Holding(null, new BigDecimal("100")),
                    new Holding("ISIN_B", null))));
  }

  @Test
  void isValuedAtTheSumOfItsHoldingsIncludingOnesWithoutAnIsin() {
    var held =
        new SecuritiesHeld(
            List.of(
                new Holding("ISIN_A", new BigDecimal("100.25")),
                new Holding(null, new BigDecimal("50.50")),
                new Holding("ISIN_B", null)));

    assertThat(held.value()).isEqualByComparingTo("150.75");
  }

  @Test
  void weighsEachHoldingAtItsShareOfTheValueHeld() {
    var held =
        new SecuritiesHeld(
            List.of(
                new Holding("ISIN_A", new BigDecimal("300000")),
                new Holding("ISIN_B", new BigDecimal("200000")),
                new Holding("ISIN_C", BigDecimal.ZERO)));

    assertThat(held.weights())
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(Map.of("ISIN_A", new BigDecimal("0.6"), "ISIN_B", new BigDecimal("0.4")));
  }

  @Test
  void hasNoWeightsWhenAValuedHoldingHasNoIsin() {
    var held =
        new SecuritiesHeld(
            List.of(
                new Holding("ISIN_A", new BigDecimal("400000")),
                new Holding(null, new BigDecimal("100000"))));

    assertThat(held.weights()).isNull();
  }

  @Test
  void hasNoWeightsWhenNothingIsHeld() {
    assertThat(new SecuritiesHeld(List.of()).weights()).isNull();
  }

  private static FundPosition position(String isin, BigDecimal marketValue) {
    return FundPosition.builder()
        .fund(TUK75)
        .navDate(LocalDate.of(2026, 12, 22))
        .accountType(SECURITY)
        .accountName("Synthetic security")
        .accountId(isin)
        .marketValue(marketValue)
        .build();
  }
}
