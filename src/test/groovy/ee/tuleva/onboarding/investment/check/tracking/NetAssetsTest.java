package ee.tuleva.onboarding.investment.check.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.check.tracking.SecuritiesHeld.Holding;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NetAssetsTest {

  private static final SecuritiesHeld OPENING_SECURITIES =
      new SecuritiesHeld(
          List.of(
              new Holding("ISIN_A", new BigDecimal("600000")),
              new Holding("ISIN_B", new BigDecimal("300000"))));

  @Test
  void theOpeningSecuritiesFractionIsTheSecuritiesShareOfTheOpeningNetAssets() {
    var netAssets =
        new NetAssets(OPENING_SECURITIES, new BigDecimal("1000000"), new BigDecimal("1010000"));

    assertThat(netAssets.openingSecuritiesValue()).isEqualByComparingTo("900000");
    assertThat(netAssets.openingSecuritiesFraction()).isEqualByComparingTo("0.9");
  }

  @Test
  void hasNoOpeningSecuritiesFractionWithoutOpeningNetAssets() {
    var netAssets = new NetAssets(OPENING_SECURITIES, BigDecimal.ZERO, new BigDecimal("1010000"));

    assertThat(netAssets.openingSecuritiesFraction()).isNull();
  }

  @Test
  void hasNoOpeningSecuritiesFractionWhenTheOpeningNetAssetsAreUnknown() {
    var netAssets = new NetAssets(OPENING_SECURITIES, null, new BigDecimal("1010000"));

    assertThat(netAssets.openingSecuritiesFraction()).isNull();
  }

  @Test
  void weighsTheOpeningHoldingsAtTheirShareOfTheOpeningSecurities() {
    var netAssets =
        new NetAssets(OPENING_SECURITIES, new BigDecimal("1000000"), new BigDecimal("1010000"));

    assertThat(netAssets.openingWeights())
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            Map.of("ISIN_A", new BigDecimal("0.666667"), "ISIN_B", new BigDecimal("0.333333")));
  }
}
