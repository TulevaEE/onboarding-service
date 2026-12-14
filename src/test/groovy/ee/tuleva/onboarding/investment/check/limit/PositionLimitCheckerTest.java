package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.*;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LEGAL_CAP_WITHOUT_A_LIMIT_ROW;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LIMIT_ROW;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.util.List;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PositionLimitCheckerTest {

  private static final RecursiveComparisonConfiguration BIG_DECIMALS_BY_VALUE =
      RecursiveComparisonConfiguration.builder()
          .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
          .build();

  private final PositionLimitChecker checker = new PositionLimitChecker();

  @Test
  void positionWithinLimits() {
    var position = position("IE00B4L5Y983", new BigDecimal("100000"));
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);
    var totalNav = new BigDecimal("1000000");

    var breaches = checker.check(TUK75, List.of(position), totalNav, List.of(limit));

    assertThat(breaches).singleElement().satisfies(b -> assertThat(b.severity()).isEqualTo(OK));
  }

  @Test
  void positionExceedsSoftLimit() {
    var position = position("IE00B4L5Y983", new BigDecimal("160000"));
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);
    var totalNav = new BigDecimal("1000000");

    var breaches = checker.check(TUK75, List.of(position), totalNav, List.of(limit));

    assertThat(breaches)
        .singleElement()
        .satisfies(
            b -> {
              assertThat(b.severity()).isEqualTo(SOFT);
              assertThat(b.actualPercent()).isEqualByComparingTo(new BigDecimal("16"));
              assertThat(b.softLimitPercent()).isEqualByComparingTo(new BigDecimal("15"));
              assertThat(b.hardLimitPercent()).isEqualByComparingTo(new BigDecimal("20"));
              assertThat(b.isin()).isEqualTo("IE00B4L5Y983");
              assertThat(b.label()).isEqualTo("iShares MSCI World");
              assertThat(b.fund()).isEqualTo(TUK75);
            });
  }

  @Test
  void positionExceedsHardLimit() {
    var position = position("IE00B4L5Y983", new BigDecimal("210000"));
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);
    var totalNav = new BigDecimal("1000000");

    var breaches = checker.check(TUK75, List.of(position), totalNav, List.of(limit));

    assertThat(breaches).singleElement().satisfies(b -> assertThat(b.severity()).isEqualTo(HARD));
  }

  @Test
  void aPositionExactlyAtItsHardLimitIsSoftBecauseOnlyExceedingTheHardLimitIsHard() {
    var position = position("IE00B4L5Y983", new BigDecimal("200000"));
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);

    var breaches =
        checker.check(TUK75, List.of(position), new BigDecimal("1000000"), List.of(limit));

    assertThat(breaches)
        .usingRecursiveFieldByFieldElementComparator(
            RecursiveComparisonConfiguration.builder()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .build())
        .containsExactly(
            new PositionBreach(
                TUK75,
                "IE00B4L5Y983",
                "iShares MSCI World",
                new BigDecimal("20"),
                new BigDecimal("15"),
                new BigDecimal("20"),
                SOFT,
                LIMIT_ROW));
  }

  @ParameterizedTest
  @EnumSource(
      value = TulevaFund.class,
      names = {"TUK75", "TUK00", "TUV100"})
  void
      aPensionFundHoldingWithNoLimitRowAboveTheThirtyPercentLegalCapIsAWarningUntilTheCheckHasRunInProduction(
          TulevaFund pensionFund) {
    var heldWithoutARow = position(pensionFund, "IE00UNKNOWN", "Unlisted fund", "300001");
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);

    var breaches =
        checker.check(
            pensionFund, List.of(heldWithoutARow), new BigDecimal("1000000"), List.of(limit));

    assertThat(breaches)
        .usingRecursiveFieldByFieldElementComparator(BIG_DECIMALS_BY_VALUE)
        .containsExactly(
            new PositionBreach(
                pensionFund,
                "IE00UNKNOWN",
                "Unlisted fund",
                new BigDecimal("30.0001"),
                new BigDecimal("30"),
                new BigDecimal("30"),
                SOFT,
                LEGAL_CAP_WITHOUT_A_LIMIT_ROW));
  }

  @Test
  void aPensionFundHoldingWithNoLimitRowAtTheThirtyPercentLegalCapIsNoBreach() {
    var heldWithoutARow = position(TUK00, "IE00UNKNOWN", "Unlisted fund", "300000");

    var breaches =
        checker.check(TUK00, List.of(heldWithoutARow), new BigDecimal("1000000"), List.of());

    assertThat(breaches)
        .usingRecursiveFieldByFieldElementComparator(BIG_DECIMALS_BY_VALUE)
        .containsExactly(
            new PositionBreach(
                TUK00,
                "IE00UNKNOWN",
                "Unlisted fund",
                new BigDecimal("30"),
                new BigDecimal("30"),
                new BigDecimal("30"),
                OK,
                LEGAL_CAP_WITHOUT_A_LIMIT_ROW));
  }

  @Test
  void
      aTkf100HoldingWithNoLimitRowAboveTheTwentyPercentLegalCapIsAWarningUntilTheCheckHasRunInProduction() {
    var heldWithoutARow = position(TKF100, "IE00UNKNOWN", "Unlisted fund", "200001");

    var breaches =
        checker.check(TKF100, List.of(heldWithoutARow), new BigDecimal("1000000"), List.of());

    assertThat(breaches)
        .usingRecursiveFieldByFieldElementComparator(BIG_DECIMALS_BY_VALUE)
        .containsExactly(
            new PositionBreach(
                TKF100,
                "IE00UNKNOWN",
                "Unlisted fund",
                new BigDecimal("20.0001"),
                new BigDecimal("20"),
                new BigDecimal("20"),
                SOFT,
                LEGAL_CAP_WITHOUT_A_LIMIT_ROW));
  }

  @Test
  void aTkf100HoldingWithNoLimitRowAtTheTwentyPercentLegalCapIsNoBreach() {
    var heldWithoutARow = position(TKF100, "IE00UNKNOWN", "Unlisted fund", "200000");

    var breaches =
        checker.check(TKF100, List.of(heldWithoutARow), new BigDecimal("1000000"), List.of());

    assertThat(breaches).extracting(PositionBreach::severity).containsExactly(OK);
  }

  @Test
  void aHoldingWithALimitRowIsCheckedAgainstItsRowNotTheLegalCap() {
    var held = position(TUV100, "IE00B4L5Y983", "Position name", "250000");
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);

    var breaches = checker.check(TUV100, List.of(held), new BigDecimal("1000000"), List.of(limit));

    assertThat(breaches)
        .usingRecursiveFieldByFieldElementComparator(BIG_DECIMALS_BY_VALUE)
        .containsExactly(
            new PositionBreach(
                TUV100,
                "IE00B4L5Y983",
                "iShares MSCI World",
                new BigDecimal("25"),
                new BigDecimal("15"),
                new BigDecimal("20"),
                HARD,
                LIMIT_ROW));
  }

  @Test
  void zeroTotalNavReturnsEmpty() {
    var position = position("IE00B4L5Y983", new BigDecimal("100000"));
    var limit = positionLimit("IE00B4L5Y983", "iShares MSCI World", 15, 20);

    var breaches = checker.check(TUK75, List.of(position), BigDecimal.ZERO, List.of(limit));

    assertThat(breaches).isEmpty();
  }

  private FundPosition position(String isin, BigDecimal marketValue) {
    return FundPosition.builder().accountId(isin).fund(TUK75).marketValue(marketValue).build();
  }

  private FundPosition position(TulevaFund fund, String isin, String name, String marketValue) {
    return FundPosition.builder()
        .fund(fund)
        .accountId(isin)
        .accountName(name)
        .marketValue(new BigDecimal(marketValue))
        .build();
  }

  private PositionLimit positionLimit(
      String isin, String label, double softPercent, double hardPercent) {
    return PositionLimit.builder()
        .isin(isin)
        .label(label)
        .fund(TUK75)
        .softLimitPercent(BigDecimal.valueOf(softPercent))
        .hardLimitPercent(BigDecimal.valueOf(hardPercent))
        .build();
  }
}
