package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.config.InstrumentTradingException;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TransactionParameterLoaderTest {

  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 1, 15);

  @Mock private ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Mock private FundLimitRepository fundLimitRepository;
  @Mock private PositionLimitRepository positionLimitRepository;
  @Mock private InstrumentReferenceRepository instruments;
  @Mock private InstrumentTradingExceptions exceptions;

  private TransactionParameterLoader loader;

  @BeforeEach
  void setUp() {
    loader =
        new TransactionParameterLoader(
            modelPortfolioAllocationRepository,
            fundLimitRepository,
            positionLimitRepository,
            new InstrumentTradingSettings(instruments, exceptions));
  }

  @Test
  void load_rejectsModelWeightsThatDoNotSumToOne() {
    var underweightAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUV100)
            .isin("IE00A")
            .weight(new BigDecimal("0.90"))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(underweightAllocation));

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Model weights do not sum to 1")
        .hasMessageContaining("fund=TUV100")
        .hasMessageContaining("sum=0.90");
  }

  @Test
  void aPositionLimitStoredInPercentReachesTheTradeEngineAsAPortfolioWeight() {
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUV100)
            .isin("IE00LIMIT")
            .weight(new BigDecimal("1.00"))
            .build();
    var limit =
        PositionLimit.builder()
            .fund(TUV100)
            .isin("IE00LIMIT")
            .softLimitPercent(new BigDecimal("19.65000000"))
            .hardLimitPercent(new BigDecimal("20.00000000"))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(allocation));
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(limit));
    givenTheInstrument("IE00LIMIT", "ETF");

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.positionLimits().get("IE00LIMIT").softLimit()).isEqualByComparingTo("0.1965");
    assertThat(result.positionLimits().get("IE00LIMIT").hardLimit()).isEqualByComparingTo("0.2000");
  }

  @Test
  void load_throwsWhenFundLimitMissing() {
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.empty());

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No fund limit found")
        .hasMessageContaining("fund=TUV100");
  }

  @Test
  void load_throwsWhenReserveSoftNull() {
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());

    var fundLimit = FundLimit.builder().fund(TUV100).reserveSoft(null).minTransaction(ZERO).build();
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(fundLimit));

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Fund limit field is missing")
        .hasMessageContaining("field=reserveSoft");
  }

  @Test
  void load_throwsWhenMinTransactionNull() {
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());

    var fundLimit = FundLimit.builder().fund(TUV100).reserveSoft(ZERO).minTransaction(null).build();
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(fundLimit));

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Fund limit field is missing")
        .hasMessageContaining("field=minTransaction");
  }

  @Test
  void load_withNullIsinAllocations_filtersThemOut() {
    var allocationWithIsin =
        ModelPortfolioAllocation.builder()
            .fund(TUV100)
            .isin("IE00A")
            .weight(new BigDecimal("1.00"))
            .build();
    var allocationWithoutIsin =
        ModelPortfolioAllocation.builder()
            .fund(TUV100)
            .isin(null)
            .weight(new BigDecimal("0.20"))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(allocationWithIsin, allocationWithoutIsin));
    givenTheInstrument("IE00A", "ETF");

    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(capOf("IE00A")));

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.modelWeights())
        .isEqualTo(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))));
  }

  @Test
  void anEtfTradesOnFtAndSellsFastAndAFundTradesThroughSebWithoutFastSellByDefault() {
    givenTheModel(row("IE00ETF", "0.60"), row("LU00FUND", "0.40"));
    givenTheInstrument("IE00ETF", "ETF");
    givenTheInstrument("LU00FUND", "FUND");

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.instrumentTypes()).isEqualTo(Map.of("IE00ETF", ETF, "LU00FUND", FUND));
    assertThat(result.orderVenues()).isEqualTo(Map.of("IE00ETF", FT, "LU00FUND", SEB));
    assertThat(result.fastSellIsins()).isEqualTo(Set.of("IE00ETF"));
  }

  @Test
  void theTypeVenueAndFastSellOnTheModelRowsNoLongerDecideHowAnInstrumentTrades() {
    givenTheModel(
        ModelPortfolioAllocation.builder()
            .fund(TUV100)
            .isin("IE00ETF")
            .weight(new BigDecimal("1.00"))
            .instrumentType(FUND)
            .orderVenue(SEB)
            .fastSell(false)
            .build());
    givenTheInstrument("IE00ETF", "ETF");

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.instrumentTypes()).isEqualTo(Map.of("IE00ETF", ETF));
    assertThat(result.orderVenues()).isEqualTo(Map.of("IE00ETF", FT));
    assertThat(result.fastSellIsins()).isEqualTo(Set.of("IE00ETF"));
  }

  @Test
  void anExceptionInForceSetsTheVenueAndFastSellItNamesAndLeavesTheRestToTheDefault() {
    givenTheModel(row("IE00SEB", "0.50"), row("IE00SLOW", "0.50"));
    givenTheInstrument("IE00SEB", "ETF");
    givenTheInstrument("IE00SLOW", "ETF");
    given(exceptions.inForceOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                "IE00SEB",
                new InstrumentTradingException("IE00SEB", AS_OF_DATE, "SEB", null, 1L),
                "IE00SLOW",
                new InstrumentTradingException("IE00SLOW", AS_OF_DATE, null, false, 2L)));

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.orderVenues()).isEqualTo(Map.of("IE00SEB", SEB, "IE00SLOW", FT));
    assertThat(result.fastSellIsins()).isEqualTo(Set.of("IE00SEB"));
  }

  @Test
  void anInstrumentOnlyThePreviousModelVersionHoldsIsTradedByItsOwnSettingsWhileItRunsOff() {
    givenTheModel(row("IE00NEW", "1.00"));
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(row("LU00OLD", "1.00")));
    givenTheInstrument("IE00NEW", "ETF");
    givenTheInstrument("LU00OLD", "FUND");

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.instrumentTypes()).isEqualTo(Map.of("IE00NEW", ETF, "LU00OLD", FUND));
    assertThat(result.orderVenues()).isEqualTo(Map.of("IE00NEW", FT, "LU00OLD", SEB));
  }

  @Test
  void aHeldInstrumentOutsideBothModelVersionsTradesByItsOwnTypeAndException() {
    givenTheModel(row("IE00MODEL", "1.00"));
    givenTheInstrument("IE00MODEL", "ETF");
    givenTheInstrument("IE00HELD", "ETF");
    given(exceptions.inForceOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                "IE00HELD",
                new InstrumentTradingException("IE00HELD", AS_OF_DATE, "SEB", false, 1L)));

    var result = loader.load(TUV100, AS_OF_DATE, List.of("IE00MODEL", "IE00HELD"));

    assertThat(result.instrumentTypes()).isEqualTo(Map.of("IE00MODEL", ETF, "IE00HELD", ETF));
    assertThat(result.orderVenues()).isEqualTo(Map.of("IE00MODEL", FT, "IE00HELD", SEB));
    assertThat(result.fastSellIsins()).isEqualTo(Set.of("IE00MODEL"));
  }

  @Test
  void aHeldInstrumentOutsideTheModelWithoutAnEtfOrFundTypeIsLeftForTheRouterToRefuseOrExclude() {
    givenTheModel(row("IE00MODEL", "1.00"));
    givenTheInstrument("IE00MODEL", "ETF");
    givenTheInstrument("XS00BOND", "BOND");
    given(instruments.findByIsin("IE00GONE")).willReturn(Optional.empty());

    var result = loader.load(TUV100, AS_OF_DATE, List.of("XS00BOND", "IE00GONE"));

    assertThat(result.instrumentTypes()).isEqualTo(Map.of("IE00MODEL", ETF));
    assertThat(result.orderVenues()).isEqualTo(Map.of("IE00MODEL", FT));
  }

  @Test
  void anInstrumentMissingFromTheInstrumentReferenceStopsTradePrepInsteadOfGuessingItsVenue() {
    givenTheModel(row("IE00GONE", "1.00"));
    given(instruments.findByIsin("IE00GONE")).willReturn(Optional.empty());

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anInstrumentWhoseTypeIsNeitherEtfNorFundStopsTradePrepInsteadOfGuessingItsVenue() {
    givenTheModel(row("XS00BOND", "1.00"));
    givenTheInstrument("XS00BOND", "BOND");

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anInstrumentWithoutATypeStopsTradePrepInsteadOfGuessingItsVenue() {
    givenTheModel(row("IE00NOTYPE", "1.00"));
    given(instruments.findByIsin("IE00NOTYPE"))
        .willReturn(Optional.of(instrument("IE00NOTYPE").build()));

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aModelInstrumentWithAPositiveWeightAndNoHardLimitInForceStopsTradePrep() {
    givenTheModel(row("IE00CAPPED", "0.60"), row("IE00UNCAPPED", "0.40"));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(capOf("IE00CAPPED")));

    assertThatThrownBy(() -> loader.load(TUV100, AS_OF_DATE, List.of()))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void aModelInstrumentAtZeroWeightNeedsNoHardLimit() {
    givenTheModel(row("IE00CAPPED", "1.00"), row("IE00RUNOFF", "0"));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(capOf("IE00CAPPED")));
    givenTheInstrument("IE00CAPPED", "ETF");
    givenTheInstrument("IE00RUNOFF", "ETF");

    var result = loader.load(TUV100, AS_OF_DATE, List.of());

    assertThat(result.positionLimits()).containsOnlyKeys("IE00CAPPED");
  }

  private void givenTheModel(ModelPortfolioAllocation... rows) {
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of(rows));
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(
            Stream.of(rows).map(ModelPortfolioAllocation::getIsin).map(this::capOf).toList());
  }

  private PositionLimit capOf(String isin) {
    return PositionLimit.builder()
        .fund(TUV100)
        .isin(isin)
        .softLimitPercent(new BigDecimal("99"))
        .hardLimitPercent(new BigDecimal("100"))
        .build();
  }

  private void givenTheInstrument(String isin, String type) {
    given(instruments.findByIsin(isin))
        .willReturn(Optional.of(instrument(isin).instrumentType(type).build()));
  }

  private static ModelPortfolioAllocation row(String isin, String weight) {
    return ModelPortfolioAllocation.builder()
        .fund(TUV100)
        .isin(isin)
        .weight(new BigDecimal(weight))
        .build();
  }

  private static FundLimit zeroFundLimit(TulevaFund fund) {
    return FundLimit.builder().fund(fund).reserveSoft(ZERO).minTransaction(ZERO).build();
  }
}
