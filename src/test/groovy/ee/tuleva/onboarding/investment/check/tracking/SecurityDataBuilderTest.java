package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.BodHolding;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.SecurityData;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.transaction.ExecutedPrice;
import ee.tuleva.onboarding.investment.transaction.ExecutedPriceSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SecurityDataBuilderTest {

  private static final LocalDate CHECK_DATE = LocalDate.of(2026, 4, 10);
  private static final LocalDate PREVIOUS_DATE = LocalDate.of(2026, 4, 9);

  @Mock PositionPriceResolver positionPriceResolver;
  @Mock NavReportHoldings navReportHoldings;
  @Mock ExecutedPriceSource executedPriceSource;
  private final PublicHolidays publicHolidays = new PublicHolidays();

  private SecurityDataBuilder builder;

  @BeforeEach
  void setUp() {
    lenient().when(navReportHoldings.find(any(), any())).thenReturn(new HoldingsAtNav(List.of()));
    builder =
        new SecurityDataBuilder(
            new HoldingPrices(
                navReportHoldings, positionPriceResolver, publicHolidays, executedPriceSource));
  }

  private void givenPrice(String isin, LocalDate date, String price) {
    given(positionPriceResolver.resolve(eq(isin), eq(date), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal(price))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(date)
                    .build()));
  }

  private ModelPortfolioAllocation allocation(String isin, String weight, LocalDate date) {
    return ModelPortfolioAllocation.builder()
        .fund(TUK75)
        .isin(isin)
        .weight(new BigDecimal(weight))
        .effectiveDate(date)
        .build();
  }

  private FundPosition position(String isin, LocalDate date, String marketValue) {
    return FundPosition.builder()
        .fund(TUK75)
        .navDate(date)
        .accountType(SECURITY)
        .accountId(isin)
        .accountName(isin)
        .marketValue(new BigDecimal(marketValue))
        .build();
  }

  @Test
  void buildSecurityDataUsesModelWeightAndComputesActualWeightFromPositions() {
    var allocations =
        List.of(allocation("ISIN_A", "0.6", CHECK_DATE), allocation("ISIN_B", "0.4", CHECK_DATE));
    var positions =
        List.of(position("ISIN_A", CHECK_DATE, "600000"), position("ISIN_B", CHECK_DATE, "400000"));
    givenPrice("ISIN_A", CHECK_DATE, "102.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");
    givenPrice("ISIN_B", CHECK_DATE, "51.00");
    givenPrice("ISIN_B", PREVIOUS_DATE, "50.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            List.of(),
            positions,
            new BigDecimal("1000000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result).hasSize(2);
    var a = result.stream().filter(s -> s.isin().equals("ISIN_A")).findFirst().orElseThrow();
    assertThat(a.modelWeight()).isEqualByComparingTo("0.6");
    assertThat(a.actualWeight()).isEqualByComparingTo("0.600000");
  }

  @Test
  void buildSecurityDataSkipsAllocationsWithNullIsin() {
    var allocations =
        List.of(
            allocation("ISIN_A", "0.5", CHECK_DATE),
            ModelPortfolioAllocation.builder()
                .fund(TUK75)
                .isin(null)
                .weight(new BigDecimal("0.5"))
                .effectiveDate(CHECK_DATE)
                .build());
    givenPrice("ISIN_A", CHECK_DATE, "100.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            List.of(),
            List.of(position("ISIN_A", CHECK_DATE, "500000")),
            new BigDecimal("1000000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result).extracting(SecurityData::isin).containsExactly("ISIN_A");
  }

  @Test
  void buildSecurityDataIgnoresPositionsWithNullAccountId() {
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var positions =
        List.of(
            position("ISIN_A", CHECK_DATE, "500000"),
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId(null)
                .accountName("unknown")
                .marketValue(new BigDecimal("500000"))
                .build());
    givenPrice("ISIN_A", CHECK_DATE, "100.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            List.of(),
            positions,
            new BigDecimal("1000000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result).hasSize(1);
    assertThat(result.getFirst().actualWeight()).isEqualByComparingTo("0.500000");
  }

  @Test
  void buildSecurityDataUsesFirstPositionWhenAccountIdDuplicated() {
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var positions =
        List.of(position("ISIN_A", CHECK_DATE, "111"), position("ISIN_A", CHECK_DATE, "999"));
    givenPrice("ISIN_A", CHECK_DATE, "100.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            List.of(),
            positions,
            new BigDecimal("1000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result.getFirst().actualWeight()).isEqualByComparingTo("0.111000");
  }

  @Test
  void buildSecurityDataAddsZeroWeightEntryForStillHeldRemovedAllocation() {
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var previousAllocations =
        List.of(
            allocation("ISIN_A", "0.6", PREVIOUS_DATE), allocation("ISIN_B", "0.4", PREVIOUS_DATE));
    var positions =
        List.of(position("ISIN_A", CHECK_DATE, "600000"), position("ISIN_B", CHECK_DATE, "400000"));
    givenPrice("ISIN_A", CHECK_DATE, "100.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");
    givenPrice("ISIN_B", CHECK_DATE, "50.00");
    givenPrice("ISIN_B", PREVIOUS_DATE, "50.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            previousAllocations,
            positions,
            new BigDecimal("1000000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result).hasSize(2);
    var b = result.stream().filter(s -> s.isin().equals("ISIN_B")).findFirst().orElseThrow();
    assertThat(b.modelWeight()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(b.actualWeight()).isEqualByComparingTo("0.400000");
  }

  @Test
  void buildSecurityDataOmitsRemovedAllocationNoLongerHeld() {
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var previousAllocations =
        List.of(
            allocation("ISIN_A", "0.6", PREVIOUS_DATE), allocation("ISIN_B", "0.4", PREVIOUS_DATE));
    var positions = List.of(position("ISIN_A", CHECK_DATE, "1000000"));
    givenPrice("ISIN_A", CHECK_DATE, "100.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            previousAllocations,
            positions,
            new BigDecimal("1000000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result).extracting(SecurityData::isin).containsExactly("ISIN_A");
  }

  @Test
  void buildSecurityDataSkipsPreviousAllocationsWithNullIsin() {
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var previousAllocations =
        List.of(
            ModelPortfolioAllocation.builder()
                .fund(TUK75)
                .isin(null)
                .weight(new BigDecimal("0.4"))
                .effectiveDate(PREVIOUS_DATE)
                .build());
    var positions = List.of(position("ISIN_A", CHECK_DATE, "1000000"));
    givenPrice("ISIN_A", CHECK_DATE, "100.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");

    var result =
        builder.buildSecurityData(
            TUK75,
            allocations,
            previousAllocations,
            positions,
            new BigDecimal("1000000"),
            CHECK_DATE,
            PREVIOUS_DATE);

    assertThat(result).extracting(SecurityData::isin).containsExactly("ISIN_A");
  }

  @Test
  void blendTransitionWeightsReturnsSecuritiesUnchangedWhenIsinSetIsStable() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, CHECK_DATE);
    var securities =
        List.of(
            new SecurityData(
                "ISIN_A", new BigDecimal("0.5"), new BigDecimal("0.55"), snapshot, snapshot));
    var allocations = List.of(allocation("ISIN_A", "0.5", CHECK_DATE));
    var previousAllocations = List.of(allocation("ISIN_A", "0.5", PREVIOUS_DATE));
    var positions = List.of(position("ISIN_A", CHECK_DATE, "550000"));

    var result =
        builder.blendTransitionWeights(
            securities, allocations, previousAllocations, positions, TUK75);

    assertThat(result).isEqualTo(securities);
  }

  @Test
  void blendTransitionWeightsUsesActualWeightForTransitioningIsin() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, CHECK_DATE);
    var securities =
        List.of(
            new SecurityData(
                "ISIN_A", new BigDecimal("0.3"), new BigDecimal("0.35"), snapshot, snapshot),
            new SecurityData(
                "ISIN_B", new BigDecimal("0.7"), new BigDecimal("0.65"), snapshot, snapshot));
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var previousAllocations =
        List.of(
            allocation("ISIN_A", "0.3", PREVIOUS_DATE), allocation("ISIN_B", "0.7", PREVIOUS_DATE));
    var positions =
        List.of(position("ISIN_A", CHECK_DATE, "350000"), position("ISIN_B", CHECK_DATE, "650000"));

    var result =
        builder.blendTransitionWeights(
            securities, allocations, previousAllocations, positions, TUK75);

    var blended = result.stream().filter(s -> s.isin().equals("ISIN_B")).findFirst().orElseThrow();
    assertThat(blended.modelWeight()).isEqualByComparingTo("0.65");
    // The transition leg takes 0.65, so the settled leg gives up exactly that much: it is scaled
    // from 0.3 to 1 - 0.65 = 0.35. Keeping its original 0.3 would leave the model weighing 0.95.
    var unchanged =
        result.stream().filter(s -> s.isin().equals("ISIN_A")).findFirst().orElseThrow();
    assertThat(unchanged.modelWeight()).isEqualByComparingTo("0.35");
    assertThat(result.stream().map(SecurityData::modelWeight).reduce(ZERO, BigDecimal::add))
        .isEqualByComparingTo("1.00");
  }

  @Test
  void blendTransitionWeightsTreatsAnInstrumentParkedAtZeroPercentAsRemoved() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, CHECK_DATE);
    var securities =
        List.of(
            new SecurityData(
                "ISIN_A", new BigDecimal("1.0"), new BigDecimal("0.35"), snapshot, snapshot),
            new SecurityData("ISIN_B", ZERO, new BigDecimal("0.65"), snapshot, snapshot));
    // The switch pipeline leaves the exiting instrument in the model at 0% until it is liquidated,
    // so it is still in the allocation table. Read by ISIN presence nothing would count as removed,
    // no blending would happen, and a holding that is 65% of the fund would be measured against a
    // model weight of zero.
    var allocations =
        List.of(allocation("ISIN_A", "1.0", CHECK_DATE), allocation("ISIN_B", "0.0", CHECK_DATE));
    var previousAllocations =
        List.of(
            allocation("ISIN_A", "0.3", PREVIOUS_DATE), allocation("ISIN_B", "0.7", PREVIOUS_DATE));
    var positions =
        List.of(position("ISIN_A", CHECK_DATE, "350000"), position("ISIN_B", CHECK_DATE, "650000"));

    var result =
        builder.blendTransitionWeights(
            securities, allocations, previousAllocations, positions, TUK75);

    var exiting = result.stream().filter(s -> s.isin().equals("ISIN_B")).findFirst().orElseThrow();
    assertThat(exiting.modelWeight()).isEqualByComparingTo("0.65");
    var settled = result.stream().filter(s -> s.isin().equals("ISIN_A")).findFirst().orElseThrow();
    assertThat(settled.modelWeight()).isEqualByComparingTo("0.35");
    assertThat(result.stream().map(SecurityData::modelWeight).reduce(ZERO, BigDecimal::add))
        .isEqualByComparingTo("1.00");
  }

  @Test
  void blendTransitionWeightsLeavesTheRestOfTheModelAloneWhenTheLegsAlreadyExceedOne() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, CHECK_DATE);
    // Both legs of a switch sit in the sleeve at once until the exiting one is excluded, so the
    // actual weights can add past 1. Rescaling then would hand the settled legs a negative model
    // weight, which is worse than leaving them where they are.
    var securities =
        List.of(
            new SecurityData(
                "ISIN_A", new BigDecimal("0.5"), new BigDecimal("0.6"), snapshot, snapshot),
            new SecurityData(
                "ISIN_B", new BigDecimal("0.5"), new BigDecimal("1.2"), snapshot, snapshot));
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var previousAllocations =
        List.of(
            allocation("ISIN_A", "0.5", PREVIOUS_DATE), allocation("ISIN_B", "0.5", PREVIOUS_DATE));
    var positions =
        List.of(
            position("ISIN_A", CHECK_DATE, "600000"), position("ISIN_B", CHECK_DATE, "1200000"));

    var result =
        builder.blendTransitionWeights(
            securities, allocations, previousAllocations, positions, TUK75);

    var settled = result.stream().filter(s -> s.isin().equals("ISIN_A")).findFirst().orElseThrow();
    assertThat(settled.modelWeight()).isEqualByComparingTo("0.5");
    var exiting = result.stream().filter(s -> s.isin().equals("ISIN_B")).findFirst().orElseThrow();
    assertThat(exiting.modelWeight()).isEqualByComparingTo("1.2");
  }

  @Test
  void blendTransitionWeightsBlendsBothAddedAndRemovedIsinsDuringAFullSwap() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, CHECK_DATE);
    var securities =
        List.of(
            new SecurityData("ISIN_A", BigDecimal.ZERO, new BigDecimal("0.4"), snapshot, snapshot),
            new SecurityData(
                "ISIN_B", new BigDecimal("1.0"), new BigDecimal("0.6"), snapshot, snapshot));
    var allocations = List.of(allocation("ISIN_A", "1.0", CHECK_DATE));
    var previousAllocations = List.of(allocation("ISIN_B", "1.0", PREVIOUS_DATE));
    var positions =
        List.of(position("ISIN_A", CHECK_DATE, "400000"), position("ISIN_B", CHECK_DATE, "600000"));

    var result =
        builder.blendTransitionWeights(
            securities, allocations, previousAllocations, positions, TUK75);

    var a = result.stream().filter(s -> s.isin().equals("ISIN_A")).findFirst().orElseThrow();
    assertThat(a.modelWeight()).isEqualByComparingTo("0.4");
    var b = result.stream().filter(s -> s.isin().equals("ISIN_B")).findFirst().orElseThrow();
    assertThat(b.modelWeight()).isEqualByComparingTo("0.6");
  }

  @Test
  void buildBodHoldingsHasNoHoldingsWhenAPriceIsMissing() {
    given(positionPriceResolver.resolve(eq("ISIN_A"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.empty());
    given(positionPriceResolver.resolve(eq("ISIN_A"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.empty());

    var result = builder.buildBodHoldings(TUK75, CHECK_DATE, PREVIOUS_DATE, Map.of("ISIN_A", ONE));

    assertThat(result).isEqualTo(new BodHoldings(null, List.of()));
  }

  @Test
  void buildBodHoldingsWeighsEachHoldingAtTheOpeningWeightItIsGiven() {
    givenPrice("ISIN_A", CHECK_DATE, "102.00");
    givenPrice("ISIN_A", PREVIOUS_DATE, "100.00");
    givenPrice("ISIN_B", CHECK_DATE, "51.00");
    givenPrice("ISIN_B", PREVIOUS_DATE, "50.00");

    var result =
        builder.buildBodHoldings(
            TUK75,
            CHECK_DATE,
            PREVIOUS_DATE,
            Map.of("ISIN_A", new BigDecimal("0.6"), "ISIN_B", new BigDecimal("0.4")));

    assertThat(result.holdings())
        .extracting(
            TrackingDifferenceCalculator.BodHolding::isin,
            TrackingDifferenceCalculator.BodHolding::weight)
        .containsExactlyInAnyOrder(
            tuple("ISIN_A", new BigDecimal("0.6")), tuple("ISIN_B", new BigDecimal("0.4")));
  }

  @Test
  void buildBodHoldingsClosesAHoldingSoldOutDuringTheDayAtItsSalePrice() {
    given(navReportHoldings.find(TUK75, PREVIOUS_DATE))
        .willReturn(
            new HoldingsAtNav(
                List.of(
                    new Line(
                        "ISIN_A",
                        new BigDecimal("5000"),
                        new BigDecimal("100.00"),
                        PREVIOUS_DATE,
                        new BigDecimal("500000")),
                    new Line("ISIN_B", ONE, ONE, PREVIOUS_DATE, ONE))));
    given(navReportHoldings.find(TUK75, CHECK_DATE))
        .willReturn(new HoldingsAtNav(List.of(new Line("ISIN_B", ONE, ONE, CHECK_DATE, ONE))));
    given(executedPriceSource.executedSellPricesByFundTradedSince(PREVIOUS_DATE, CHECK_DATE))
        .willReturn(
            Map.of(
                TUK75,
                Map.of(
                    "ISIN_A",
                    new ExecutedPrice(
                        new BigDecimal("102.00"), new BigDecimal("5000"), CHECK_DATE))));

    var result = builder.buildBodHoldings(TUK75, CHECK_DATE, PREVIOUS_DATE, Map.of("ISIN_A", ONE));

    assertThat(result)
        .isEqualTo(
            new BodHoldings(
                List.of(
                    new BodHolding(
                        "ISIN_A",
                        ONE,
                        new PriceSnapshot(new BigDecimal("102.00"), CHECK_DATE),
                        new PriceSnapshot(new BigDecimal("100.00"), PREVIOUS_DATE))),
                List.of()));
  }

  @Test
  void buildBodHoldingsHasNoHoldingsAndNamesAHoldingThatLeftTheNavReportWithoutAListedSale() {
    given(navReportHoldings.find(TUK75, PREVIOUS_DATE))
        .willReturn(
            new HoldingsAtNav(
                List.of(
                    new Line(
                        "ISIN_A",
                        new BigDecimal("5000"),
                        new BigDecimal("100.00"),
                        PREVIOUS_DATE,
                        new BigDecimal("500000")),
                    new Line("ISIN_B", ONE, ONE, PREVIOUS_DATE, ONE))));
    given(navReportHoldings.find(TUK75, CHECK_DATE))
        .willReturn(new HoldingsAtNav(List.of(new Line("ISIN_B", ONE, ONE, CHECK_DATE, ONE))));
    given(executedPriceSource.executedSellPricesByFundTradedSince(PREVIOUS_DATE, CHECK_DATE))
        .willReturn(Map.of());

    var result =
        builder.buildBodHoldings(
            TUK75,
            CHECK_DATE,
            PREVIOUS_DATE,
            Map.of("ISIN_A", new BigDecimal("0.5"), "ISIN_B", new BigDecimal("0.5")));

    assertThat(result)
        .isEqualTo(
            new BodHoldings(
                null, List.of(new UnmatchedExit("ISIN_A", new BigDecimal("5000"), null))));
  }

  @Test
  void isStaleDateIsFalseWhenSnapshotDateIsNull() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, null);
    assertThat(SecurityDataBuilder.isStaleDate(snapshot, CHECK_DATE)).isFalse();
  }

  @Test
  void isStaleDateIsFalseWhenSnapshotDateMatchesExpected() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, CHECK_DATE);
    assertThat(SecurityDataBuilder.isStaleDate(snapshot, CHECK_DATE)).isFalse();
  }

  @Test
  void isStaleDateIsTrueWhenSnapshotDateDiffersFromExpected() {
    var snapshot = new PriceSnapshot(BigDecimal.TEN, PREVIOUS_DATE);
    assertThat(SecurityDataBuilder.isStaleDate(snapshot, CHECK_DATE)).isTrue();
  }
}
