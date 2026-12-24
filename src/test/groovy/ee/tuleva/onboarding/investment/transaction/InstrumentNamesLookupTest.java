package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentNamesLookup.InstrumentNames;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class InstrumentNamesLookupTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 12, 10);
  private static final LocalDate CURRENT_VERSION = LocalDate.of(2026, 12, 1);
  private static final LocalDate OLDER_VERSION = LocalDate.of(2026, 6, 1);

  private final ModelPortfolioAllocationRepository allocations =
      mock(ModelPortfolioAllocationRepository.class);
  private final InstrumentReferenceRepository instruments =
      mock(InstrumentReferenceRepository.class);
  private final InstrumentNamesLookup lookup = new InstrumentNamesLookup(allocations, instruments);

  @Test
  void theCurrentVersionsTickersAreTheOnesTheBrokerFilesKeepUsingButTheNameIsTheReferences() {
    var named = row(1L, CURRENT_VERSION, "IE0000000001", "Model label", "MDL.DE", "MDL GY");
    given(allocations.findLatestByFundAsOf(TKF100, TRADE_DATE)).willReturn(List.of(named));
    given(
            allocations.findByIsinInAndEffectiveDateLessThanEqual(
                List.of("IE0000000001"), TRADE_DATE))
        .willReturn(List.of(named));
    given(instruments.findByIsin("IE0000000001"))
        .willReturn(
            Optional.of(
                instrument("IE0000000001")
                    .displayName("Reference name")
                    .ric("REF.DE")
                    .bloombergTicker("REF GY")
                    .build()));

    assertThat(lookup.theDaysNames(List.of(batch()), List.of(), TRADE_DATE))
        .isEqualTo(
            new InstrumentNames(
                Map.of("IE0000000001", "Reference name"),
                Map.of("IE0000000001", "MDL.DE"),
                Map.of("IE0000000001", "MDL GY")));
  }

  @Test
  void anInstrumentMissingFromTheReferenceHasNoNameEvenWhenTheModelLabelsIt() {
    var labelled = row(1L, CURRENT_VERSION, "IE0000000001", "Model label", "MDL.DE", "MDL GY");
    given(allocations.findLatestByFundAsOf(TKF100, TRADE_DATE)).willReturn(List.of(labelled));
    given(
            allocations.findByIsinInAndEffectiveDateLessThanEqual(
                List.of("IE0000000001"), TRADE_DATE))
        .willReturn(List.of(labelled));
    given(instruments.findByIsin("IE0000000001")).willReturn(Optional.empty());

    assertThat(lookup.theDaysNames(List.of(batch()), List.of(), TRADE_DATE).displayNames())
        .isEmpty();
  }

  @Test
  void
      aVersionWrittenWithWeightsOnlyTakesItsTickersFromTheNewestOlderModelRowThenFromTheInstrumentReference() {
    var weightsOnly = row(3L, CURRENT_VERSION, "IE0000000001", null, null, null);
    var olderWithALabel = row(2L, OLDER_VERSION, "IE0000000001", "Older label", null, null);
    var oldestWithATicker =
        row(1L, LocalDate.of(2026, 1, 1), "IE0000000001", "Oldest", "OLD.DE", null);
    given(allocations.findLatestByFundAsOf(TKF100, TRADE_DATE)).willReturn(List.of(weightsOnly));
    given(
            allocations.findByIsinInAndEffectiveDateLessThanEqual(
                List.of("IE0000000001"), TRADE_DATE))
        .willReturn(List.of(oldestWithATicker, weightsOnly, olderWithALabel));
    given(instruments.findByIsin("IE0000000001"))
        .willReturn(
            Optional.of(
                instrument("IE0000000001")
                    .displayName("Reference name")
                    .ric("REF.DE")
                    .bloombergTicker("REF GY")
                    .build()));

    assertThat(lookup.theDaysNames(List.of(batch()), List.of(), TRADE_DATE))
        .isEqualTo(
            new InstrumentNames(
                Map.of("IE0000000001", "Reference name"),
                Map.of("IE0000000001", "OLD.DE"),
                Map.of("IE0000000001", "REF GY")));
  }

  @Test
  void anInstrumentNoModelRowEverNamedTakesItsRicFromTheReferencesRicFieldNotItsYahooTicker() {
    var withRic = row(3L, CURRENT_VERSION, "IE0000000001", null, null, null);
    var withYahooOnly = row(4L, CURRENT_VERSION, "IE0000000002", null, null, null);
    given(allocations.findLatestByFundAsOf(TKF100, TRADE_DATE))
        .willReturn(List.of(withRic, withYahooOnly));
    given(
            allocations.findByIsinInAndEffectiveDateLessThanEqual(
                List.of("IE0000000001", "IE0000000002"), TRADE_DATE))
        .willReturn(List.of(withRic, withYahooOnly));
    given(instruments.findByIsin("IE0000000001"))
        .willReturn(
            Optional.of(
                instrument("IE0000000001")
                    .displayName("With a RIC")
                    .ric("RIC.DE")
                    .yahooTicker("YAHOO.F")
                    .build()));
    given(instruments.findByIsin("IE0000000002"))
        .willReturn(
            Optional.of(
                instrument("IE0000000002")
                    .displayName("Yahoo only")
                    .yahooTicker("YAHOO2.F")
                    .build()));

    assertThat(lookup.theDaysNames(List.of(batch()), List.of(), TRADE_DATE).rics())
        .isEqualTo(Map.of("IE0000000001", "RIC.DE"));
  }

  @Test
  void anInstrumentTradedOutsideBothModelVersionsIsNamedFromTheInstrumentReference() {
    var inTheModel = row(3L, CURRENT_VERSION, "IE0000000001", "Model label", "MOD.DE", "MOD GY");
    given(allocations.findLatestByFundAsOf(TKF100, TRADE_DATE)).willReturn(List.of(inTheModel));
    given(
            allocations.findByIsinInAndEffectiveDateLessThanEqual(
                List.of("IE0000000001", "IE0000000009"), TRADE_DATE))
        .willReturn(List.of(inTheModel));
    given(instruments.findByIsin("IE0000000001"))
        .willReturn(Optional.of(instrument("IE0000000001").displayName("In the model").build()));
    given(instruments.findByIsin("IE0000000009"))
        .willReturn(
            Optional.of(
                instrument("IE0000000009")
                    .displayName("Held, not in the model")
                    .ric("HELD.DE")
                    .bloombergTicker("HELD GY")
                    .build()));

    assertThat(
            lookup.theDaysNames(
                List.of(batch()), List.of("IE0000000001", "IE0000000009"), TRADE_DATE))
        .isEqualTo(
            new InstrumentNames(
                Map.of("IE0000000001", "In the model", "IE0000000009", "Held, not in the model"),
                Map.of("IE0000000001", "MOD.DE", "IE0000000009", "HELD.DE"),
                Map.of("IE0000000001", "MOD GY", "IE0000000009", "HELD GY")));
  }

  private static TransactionBatch batch() {
    return TransactionBatch.builder().fund(TKF100).createdBy("system").build();
  }

  private static ModelPortfolioAllocation row(
      Long id,
      LocalDate version,
      String isin,
      @Nullable String label,
      @Nullable String ticker,
      @Nullable String bbgTicker) {
    return ModelPortfolioAllocation.builder()
        .id(id)
        .fund(TKF100)
        .effectiveDate(version)
        .isin(isin)
        .weight(BigDecimal.ONE)
        .label(label)
        .ticker(ticker)
        .bbgTicker(bbgTicker)
        .build();
  }
}
