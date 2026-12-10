package ee.tuleva.onboarding.investment.transaction.portfolio;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisCarriedTotalRebuildSlot.FundRowChange;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CostBasisCarriedTotalRebuildSlotTest {

  private static final String NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH = "2026-12-10T19:00:00Z";
  private static final LocalDate DAY_ONE = LocalDate.of(2026, 11, 24);
  private static final LocalDate DAY_TWO = LocalDate.of(2026, 11, 25);

  @Mock private PortfolioCostBasisSelfHealJob selfHealJob;
  @Mock private PortfolioCostBasisRepository repository;

  @Test
  void onTheTenthOfDecember_rebuildsEveryFundFromItsBaseline() {
    slotAt(NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH).rebuildFromTheBaselineWithTheCarriedTotal();

    verify(selfHealJob).rebuildFromBaseline();
  }

  @Test
  void onTheTenthOfDecemberInTallinnWhileUtcIsStillOnTheNinth_rebuilds() {
    slotAt("2026-12-09T22:30:00Z").rebuildFromTheBaselineWithTheCarriedTotal();

    verify(selfHealJob).rebuildFromBaseline();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "2026-12-09T19:00:00Z",
        "2026-12-10T22:30:00Z",
        "2026-12-11T19:00:00Z",
        "2027-12-10T19:00:00Z"
      })
  void onAnyOtherTallinnDay_leavesTheLedgerUntouched(String instant) {
    List<FundRowChange> changes = slotAt(instant).rebuildFromTheBaselineWithTheCarriedTotal();

    assertThat(changes).isEmpty();
    verifyNoInteractions(selfHealJob, repository);
  }

  @Test
  void rebuild_countsEachFundsRowsBeforeAndAfterAndTheRowsWhoseFiguresChanged() {
    given(repository.findAll())
        .willReturn(
            List.of(
                row(TUK75, "IE000QWCYQT0", DAY_ONE, "1000.00"),
                row(TUK75, "IE000QWCYQT0", DAY_TWO, "1000.40"),
                row(TUV100, "IE000I9HGDZ3", DAY_ONE, "500.00")),
            List.of(
                row(TUK75, "IE000QWCYQT0", DAY_ONE, "1000.00"),
                row(TUK75, "IE000QWCYQT0", DAY_TWO, "1000.00"),
                row(TUV100, "IE000I9HGDZ3", DAY_ONE, "500.00"),
                row(TUV100, "IE000I9HGDZ3", DAY_TWO, "500.00")));

    List<FundRowChange> changes =
        slotAt(NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH)
            .rebuildFromTheBaselineWithTheCarriedTotal();

    assertThat(changes)
        .containsExactlyInAnyOrder(
            new FundRowChange(TUK75.getIsin(), 2, 2, 1),
            new FundRowChange(TUV100.getIsin(), 1, 2, 1));
  }

  @Test
  void rebuild_treatsTheSameFigureAtAnotherScaleAsUnchanged() {
    given(repository.findAll())
        .willReturn(
            List.of(row(TUK75, "IE000QWCYQT0", DAY_ONE, "1000.00")),
            List.of(row(TUK75, "IE000QWCYQT0", DAY_ONE, "1000.0")));

    assertThat(
            slotAt(NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH)
                .rebuildFromTheBaselineWithTheCarriedTotal())
        .containsExactly(new FundRowChange(TUK75.getIsin(), 1, 1, 0));
  }

  @Test
  void aFailedRebuild_stillReadsTheLedgerAfterwardsAndFailsTheRun() {
    given(repository.findAll()).willReturn(List.of());
    willThrow(new IllegalStateException("Cost-basis rebuild from baseline failed"))
        .given(selfHealJob)
        .rebuildFromBaseline();

    assertThatThrownBy(
            () ->
                slotAt(NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH)
                    .rebuildFromTheBaselineWithTheCarriedTotal())
        .isInstanceOf(IllegalStateException.class);
    verify(repository, times(2)).findAll();
  }

  @Test
  void aFailedRebuild_keepsItsOwnErrorWhenTheLedgerCannotBeReadAfterwards() {
    IllegalStateException rebuildFailure =
        new IllegalStateException("Cost-basis rebuild from baseline failed");
    IllegalStateException readFailure = new IllegalStateException("Ledger read failed");
    given(repository.findAll()).willReturn(List.of()).willThrow(readFailure);
    willThrow(rebuildFailure).given(selfHealJob).rebuildFromBaseline();

    assertThatThrownBy(
            () ->
                slotAt(NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH)
                    .rebuildFromTheBaselineWithTheCarriedTotal())
        .isSameAs(rebuildFailure)
        .hasSuppressedException(readFailure);
  }

  @Test
  void rebuild_countsARowWhoseDeltaQuantityAloneChangedAsChanged() {
    PortfolioCostBasis before = row(TUK75, "IE000QWCYQT0", DAY_ONE, "1000.00");
    PortfolioCostBasis after = row(TUK75, "IE000QWCYQT0", DAY_ONE, "1000.00");
    after.setDeltaQuantity(new BigDecimal("5.0000"));
    given(repository.findAll()).willReturn(List.of(before), List.of(after));

    assertThat(
            slotAt(NINE_IN_THE_EVENING_IN_TALLINN_ON_THE_TENTH)
                .rebuildFromTheBaselineWithTheCarriedTotal())
        .containsExactly(new FundRowChange(TUK75.getIsin(), 1, 1, 1));
  }

  private CostBasisCarriedTotalRebuildSlot slotAt(String instant) {
    return new CostBasisCarriedTotalRebuildSlot(
        Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), selfHealJob, repository);
  }

  private static PortfolioCostBasis row(
      TulevaFund fund, String instrumentIsin, LocalDate asOfDate, String totalCost) {
    return PortfolioCostBasis.builder()
        .fundIsin(fund.getIsin())
        .instrumentIsin(instrumentIsin)
        .asOfDate(asOfDate)
        .quantity(new BigDecimal("100.0000"))
        .avgUnitCost(new BigDecimal("10.00000000"))
        .totalCost(new BigDecimal(totalCost))
        .source("TEST")
        .build();
  }
}
