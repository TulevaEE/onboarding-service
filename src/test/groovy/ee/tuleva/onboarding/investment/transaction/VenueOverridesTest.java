package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VenueOverridesTest {

  private static final PositionSnapshot HOLDING_A =
      new PositionSnapshot("IE00A", new BigDecimal("540000"));
  private static final PositionSnapshot HOLDING_B =
      new PositionSnapshot("IE00B", new BigDecimal("270000"));
  private static final PositionSnapshot HOLDING_C =
      new PositionSnapshot("IE00C", new BigDecimal("90000"));

  @Test
  void routesTheNamedEtfThroughTheChosenVenueAndKeepsTheModelVenueOfTheOthers() {
    var input =
        input()
            .positions(List.of(HOLDING_A, HOLDING_B, HOLDING_C))
            .modelWeights(modelWeights("0.60", "0.30", "0.10"))
            .instrumentTypes(Map.of("IE00A", ETF, "IE00B", ETF, "IE00C", FUND))
            .orderVenues(Map.of("IE00A", FT, "IE00B", FT, "IE00C", SEB))
            .build();

    var overridden = VenueOverrides.appliedTo(input, List.of(new VenueOverride("IE00A", SEB)));

    assertThat(overridden)
        .isEqualTo(
            input()
                .positions(List.of(HOLDING_A, HOLDING_B, HOLDING_C))
                .modelWeights(modelWeights("0.60", "0.30", "0.10"))
                .instrumentTypes(Map.of("IE00A", ETF, "IE00B", ETF, "IE00C", FUND))
                .orderVenues(Map.of("IE00A", SEB, "IE00B", FT, "IE00C", SEB))
                .build());
  }

  @Test
  void routesAnEtfTheModelSendsThroughSebBackToFt() {
    var input =
        input()
            .positions(List.of(HOLDING_A))
            .modelWeights(modelWeights("0.60", "0.30", "0.10"))
            .instrumentTypes(Map.of("IE00B", ETF))
            .orderVenues(Map.of("IE00B", SEB))
            .build();

    var overridden = VenueOverrides.appliedTo(input, List.of(new VenueOverride("IE00B", FT)));

    assertThat(overridden.orderVenues()).isEqualTo(Map.of("IE00B", FT));
  }

  @Test
  void noOverrides_returnTheInputUnchanged() {
    var input =
        input()
            .positions(List.of(HOLDING_A))
            .modelWeights(modelWeights("0.60", "0.30", "0.10"))
            .build();

    assertThat(VenueOverrides.appliedTo(input, List.of())).isSameAs(input);
  }

  @Test
  void forAnIndexFund_isRejectedBecauseIndexFundsAlwaysGoThroughSeb() {
    var input =
        input()
            .positions(List.of(HOLDING_A, HOLDING_C))
            .modelWeights(modelWeights("0.60", "0.30", "0.10"))
            .instrumentTypes(Map.of("IE00A", ETF, "IE00C", FUND))
            .orderVenues(Map.of("IE00A", FT, "IE00C", SEB))
            .build();

    assertThatThrownBy(
            () -> VenueOverrides.appliedTo(input, List.of(new VenueOverride("IE00C", SEB))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void forAnInstrumentTheFundNeitherHoldsNorHasInItsModel_isRejected() {
    var input =
        input()
            .positions(List.of(HOLDING_A))
            .modelWeights(modelWeights("0.60", "0.30", "0.10"))
            .build();

    assertThatThrownBy(
            () -> VenueOverrides.appliedTo(input, List.of(new VenueOverride("IE00X", SEB))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void namingOneInstrumentTwice_isRejected() {
    var input =
        input()
            .positions(List.of(HOLDING_A))
            .modelWeights(modelWeights("0.60", "0.30", "0.10"))
            .instrumentTypes(Map.of("IE00A", ETF))
            .orderVenues(Map.of("IE00A", FT))
            .build();

    assertThatThrownBy(
            () ->
                VenueOverrides.appliedTo(
                    input,
                    List.of(new VenueOverride("IE00A", SEB), new VenueOverride("IE00A", FT))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static List<ModelWeight> modelWeights(String a, String b, String c) {
    return List.of(
        new ModelWeight("IE00A", new BigDecimal(a)),
        new ModelWeight("IE00B", new BigDecimal(b)),
        new ModelWeight("IE00C", new BigDecimal(c)));
  }

  private static FundTransactionInput.FundTransactionInputBuilder input() {
    return FundTransactionInput.builder()
        .fund(TUV100)
        .grossPortfolioValue(new BigDecimal("1000000"))
        .cashBuffer(ZERO)
        .liabilities(ZERO)
        .freeCash(new BigDecimal("100000"))
        .minTransactionThreshold(new BigDecimal("5000"));
  }
}
