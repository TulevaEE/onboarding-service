package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NavNetAssetsTest {

  private static final LocalDate PREVIOUS_DATE = LocalDate.of(2026, 12, 22);
  private static final LocalDate CHECK_DATE = LocalDate.of(2026, 12, 23);

  @Mock NavReportHoldings navReportHoldings;
  @InjectMocks NavNetAssets navNetAssets;

  @Test
  void valuesTheSecuritiesAtTheNavsValuesAndKeepsTheCustodiansOtherLines() {
    givenTheNavValuedTheSecuritiesAt(PREVIOUS_DATE, "1000000");
    givenTheNavValuedTheSecuritiesAt(CHECK_DATE, "1020000");

    var netAssets =
        navNetAssets.between(
            TUV100,
            PREVIOUS_DATE,
            CHECK_DATE,
            custodian("1005000", "990000"),
            custodian("1018000", "1010000"));

    assertThat(netAssets)
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new NetAssets(held("1000000"), new BigDecimal("1015000"), new BigDecimal("1028000")));
  }

  @Test
  void keepsTheCustodiansSecuritiesValuesForBothDaysWhenThePreviousDayHasNoNavSecurities() {
    given(navReportHoldings.find(TUV100, PREVIOUS_DATE)).willReturn(new HoldingsAtNav(List.of()));
    givenTheNavValuedTheSecuritiesAt(CHECK_DATE, "1020000");

    var netAssets =
        navNetAssets.between(
            TUV100,
            PREVIOUS_DATE,
            CHECK_DATE,
            custodian("1005000", "990000"),
            custodian("1018000", "1010000"));

    assertThat(netAssets)
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new NetAssets(held("990000"), new BigDecimal("1005000"), new BigDecimal("1018000")));
  }

  @Test
  void keepsTheCustodiansSecuritiesValuesForBothDaysWhenTheCheckDayHasNoNavSecurities() {
    givenTheNavValuedTheSecuritiesAt(PREVIOUS_DATE, "1000000");
    given(navReportHoldings.find(TUV100, CHECK_DATE)).willReturn(new HoldingsAtNav(List.of()));

    var netAssets =
        navNetAssets.between(
            TUV100,
            PREVIOUS_DATE,
            CHECK_DATE,
            custodian("1005000", "990000"),
            custodian("1018000", "1010000"));

    assertThat(netAssets)
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new NetAssets(held("990000"), new BigDecimal("1005000"), new BigDecimal("1018000")));
  }

  @Test
  void leavesTheOpeningNetAssetsUnknownWhenTheCustodianReportedNoNetAssetsThatDay() {
    givenTheNavValuedTheSecuritiesAt(PREVIOUS_DATE, "1000000");
    givenTheNavValuedTheSecuritiesAt(CHECK_DATE, "1020000");

    var netAssets =
        navNetAssets.between(
            TUV100,
            PREVIOUS_DATE,
            CHECK_DATE,
            new CustodianNetAssets(null, held("0")),
            custodian("1018000", "1010000"));

    assertThat(netAssets)
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new NetAssets(held("1000000"), null, new BigDecimal("1028000")));
  }

  private void givenTheNavValuedTheSecuritiesAt(LocalDate navDate, String value) {
    given(navReportHoldings.find(TUV100, navDate))
        .willReturn(
            new HoldingsAtNav(
                List.of(new Line("ISIN_A", null, BigDecimal.ONE, navDate, new BigDecimal(value)))));
  }

  private static CustodianNetAssets custodian(String total, String securities) {
    return new CustodianNetAssets(new BigDecimal(total), held(securities));
  }

  private static SecuritiesHeld held(String value) {
    return new SecuritiesHeld(List.of(new SecuritiesHeld.Holding("ISIN_A", new BigDecimal(value))));
  }
}
