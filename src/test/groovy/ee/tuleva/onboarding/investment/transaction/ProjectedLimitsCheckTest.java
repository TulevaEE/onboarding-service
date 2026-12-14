package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.LiabilityBreakdowns.reservingPayouts;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.LIMITS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_NOT_CHECKED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_B;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_C;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.holding;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.investment.check.limit.OwnershipBasis;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProjectedLimitsCheckTest {

  private static final Map<String, PositionLimitSnapshot> LIMITS_OF_A_AND_B =
      Map.of(
          FUND_A, new PositionLimitSnapshot(new BigDecimal("0.10"), new BigDecimal("0.15")),
          FUND_B, new PositionLimitSnapshot(new BigDecimal("0.05"), new BigDecimal("0.08")));

  private static final OwnershipBasis OWNERSHIP =
      new OwnershipBasis(
          new BigDecimal("20"),
          new BigDecimal("25"),
          LocalDate.of(2026, 11, 30),
          Map.of(FUND_A, new BigDecimal("1000000")),
          Set.of(FUND_C));

  @Test
  void aBuyThatTakesAPositionOverItsHardLimit_isAnError() {
    var findings = positionLimits(Map.of(FUND_A, "100000"), etf(BUY, FUND_A, "60000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.error(
                LIMITS,
                POSITION_LIMIT,
                FUND_A,
                "The trades take a position over its hard limit: IE00000000A1 10.00% → 16.00% of"
                    + " the fund's NAV (soft 10.00%, hard 15.00%)"));
  }

  @Test
  void aBuyCappedJustUnderTheHardLimit_isOnlyASoftLimitWarning_notAnError() {
    var findings = positionLimits(Map.of(FUND_A, "100000"), etf(BUY, FUND_A, "49900"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                FUND_A,
                "A position is over its soft limit after the trades: IE00000000A1 10.00% → 14.99%"
                    + " of the fund's NAV (soft 10.00%, hard 15.00%)"));
  }

  @Test
  void aPositionOverItsHardLimitThatTheSalesLowerButNotUnderIt_isAnError() {
    var findings = positionLimits(Map.of(FUND_A, "200000"), etf(SELL, FUND_A, "30000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.error(
                LIMITS,
                POSITION_LIMIT,
                FUND_A,
                "A position stays over its hard limit after the trades: IE00000000A1 20.00% →"
                    + " 17.00% of the fund's NAV (soft 10.00%, hard 15.00%)"));
  }

  @Test
  void aHeldPositionOverItsHardLimitWithNoTradeOnIt_isAnError() {
    var findings =
        positionLimits(Map.of(FUND_A, "50000", FUND_B, "90000"), etf(BUY, FUND_A, "10000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.error(
                LIMITS,
                POSITION_LIMIT,
                FUND_B,
                "A position stays over its hard limit after the trades: IE00000000B2 9.00% →"
                    + " 9.00% of the fund's NAV (soft 5.00%, hard 8.00%)"));
  }

  @Test
  void aPositionOverItsHardLimit_isClearedBySalesThatTakeItUnderTheHardLimit() {
    var findings = positionLimits(Map.of(FUND_B, "90000"), etf(SELL, FUND_B, "40000"));

    assertThat(findings).isEmpty();
  }

  @Test
  void aHeldPositionOverOnlyItsSoftLimitWithNoTradeOnIt_isLeftToTheDailyLimitCheck() {
    var findings =
        positionLimits(Map.of(FUND_A, "50000", FUND_B, "60000"), etf(BUY, FUND_A, "10000"));

    assertThat(findings).isEmpty();
  }

  @Test
  void aBuyOverTheSoftLimitButUnderTheHard_isAWarning_andOneWithinBothIsNothing() {
    var findings =
        positionLimits(
            Map.of(FUND_A, "50000", FUND_B, "50000"),
            etf(BUY, FUND_A, "10000"),
            etf(BUY, FUND_B, "10000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                FUND_B,
                "A position is over its soft limit after the trades: IE00000000B2 5.00% → 6.00%"
                    + " of the fund's NAV (soft 5.00%, hard 8.00%)"));
  }

  @Test
  void positionsAreWeighedAgainstTheNav_likeTheEngineCapsThem_notAgainstTheGrossAssets() {
    var input =
        holding(Map.of(FUND_A, "100000"), "900000").liabilities(new BigDecimal("100000")).build();
    var orders = List.of(etf(BUY, FUND_A, "49000").build());

    var findings =
        ProjectedLimitsCheck.check(
            ProjectedPortfolio.of(input, orders), orders, LIMITS_OF_A_AND_B, Optional.empty());

    assertThat(findings)
        .extracting(PreTradeFinding::severity)
        .containsExactly(PreTradeSeverity.ERROR);
  }

  @Test
  void aBuyThatTakesOwnershipOfTheUnderlyingFundToItsHardLimit_isAnError() {
    var findings = ownership(Map.of(FUND_A, "200000"), etf(BUY, FUND_A, "50000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.error(
                LIMITS,
                OWNERSHIP_LIMIT,
                FUND_A,
                "Ownership at its hard limit: IE00000000A1 25% of its underlying fund after the"
                    + " trades (soft 20%, hard 25%)"));
  }

  @Test
  void aBuyThatTakesOwnershipOverTheSoftLimit_isAWarning() {
    var findings = ownership(Map.of(FUND_A, "200000"), etf(BUY, FUND_A, "10000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                OWNERSHIP_LIMIT,
                FUND_A,
                "Ownership over its soft limit: IE00000000A1 21% of its underlying fund after the"
                    + " trades (soft 20%, hard 25%)"));
  }

  @Test
  void
      aBuyOfAFundWithoutARecordedSize_saysOwnershipWasNotChecked_andAFundLeftOutByDesignSaysNothing() {
    var findings =
        ownership(
            Map.of(FUND_B, "10000", FUND_C, "10000"),
            etf(BUY, FUND_B, "5000"),
            etf(BUY, FUND_C, "5000"));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                OWNERSHIP_NOT_CHECKED,
                FUND_B,
                "Ownership of IE00000000B2 not checked: no size of the underlying fund on record"
                    + " (ownership check of 2026-11-30)"));
  }

  @Test
  void aBuyThatKeepsOwnershipUnderTheSoftLimit_hasNoOwnershipFinding() {
    assertThat(ownership(Map.of(FUND_A, "100000"), etf(BUY, FUND_A, "50000"))).isEmpty();
  }

  @Test
  void aFundWithAnOwnershipLimitButNoOwnershipCheckYet_saysSoWithoutACheckDate() {
    var orders = List.of(etf(BUY, FUND_A, "5000").build());
    var withoutSizes =
        new OwnershipBasis(new BigDecimal("20"), new BigDecimal("25"), null, Map.of(), Set.of());

    var findings =
        ProjectedLimitsCheck.check(
            portfolio(Map.of(FUND_A, "10000"), orders),
            orders,
            Map.of(),
            Optional.of(withoutSizes));

    assertThat(findings)
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                OWNERSHIP_NOT_CHECKED,
                FUND_A,
                "Ownership of IE00000000A1 not checked: no size of the underlying fund on record"));
  }

  @Test
  void aFundWithoutAnOwnershipLimit_hasNoOwnershipFindings() {
    var orders = List.of(etf(BUY, FUND_B, "5000").build());

    var findings =
        ProjectedLimitsCheck.check(
            portfolio(Map.of(FUND_B, "10000"), orders), orders, Map.of(), Optional.empty());

    assertThat(findings).isEmpty();
  }

  @Test
  void
      aHeldPositionOverItsHardLimitOfSecuritiesAndCash_butUnderItOfTheNavWithReceivables_isNoError() {
    var input =
        holding(Map.of(FUND_A, "160000"), "840000").receivables(new BigDecimal("100000")).build();

    assertThat(
            ProjectedLimitsCheck.check(
                ProjectedPortfolio.of(input, List.of()),
                List.of(),
                LIMITS_OF_A_AND_B,
                Optional.empty()))
        .isEmpty();
  }

  @Test
  void
      aHeldPositionUnderItsHardLimitOfTheGrossAssets_butOverItOfTheNavAnOverdraftLowers_isAnError() {
    var input =
        holding(Map.of(FUND_A, "140000", FUND_C, "810000"), "-100000")
            .appliedCash(new BigDecimal("-100000"))
            .build();

    assertThat(
            ProjectedLimitsCheck.check(
                ProjectedPortfolio.of(input, List.of()),
                List.of(),
                LIMITS_OF_A_AND_B,
                Optional.empty()))
        .extracting(PreTradeFinding::severity, PreTradeFinding::isin)
        .containsExactly(tuple(PreTradeSeverity.ERROR, FUND_A));
  }

  @Test
  void onAPayoutDayAHoldingWithinItsHardLimitOfTheNav_isNoError_evenWhenThePayoutWouldTakeItOver() {
    var reservedPayouts = new BigDecimal("20000");
    var input =
        holding(Map.of(FUND_A, "297000", FUND_C, "703000"), "0")
            .liabilities(reservedPayouts)
            .liabilityBreakdown(reservingPayouts(reservedPayouts))
            .build();

    assertThat(
            ProjectedLimitsCheck.check(
                ProjectedPortfolio.of(input, List.of()),
                List.of(),
                Map.of(
                    FUND_A,
                    new PositionLimitSnapshot(new BigDecimal("0.2965"), new BigDecimal("0.30"))),
                Optional.empty()))
        .isEmpty();
  }

  private static List<PreTradeFinding> positionLimits(
      Map<String, String> holdings, TransactionOrder.TransactionOrderBuilder... orders) {
    List<TransactionOrder> built = built(orders);
    return ProjectedLimitsCheck.check(
        portfolio(holdings, built), built, LIMITS_OF_A_AND_B, Optional.empty());
  }

  private static List<PreTradeFinding> ownership(
      Map<String, String> holdings, TransactionOrder.TransactionOrderBuilder... orders) {
    List<TransactionOrder> built = built(orders);
    return ProjectedLimitsCheck.check(
        portfolio(holdings, built), built, Map.of(), Optional.of(OWNERSHIP));
  }

  private static List<TransactionOrder> built(TransactionOrder.TransactionOrderBuilder... orders) {
    return java.util.Arrays.stream(orders)
        .map(TransactionOrder.TransactionOrderBuilder::build)
        .toList();
  }

  private static ProjectedPortfolio portfolio(
      Map<String, String> holdings, List<TransactionOrder> orders) {
    BigDecimal held =
        holdings.values().stream().map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add);
    String cash = new BigDecimal("1000000").subtract(held).toPlainString();
    return ProjectedPortfolio.of(holding(holdings, cash).build(), orders);
  }
}
