package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.transaction.CommandOutcome.StoppedByInputGates;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.HoldingMismatch;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoReportSecurities;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.RegisterNotRefreshed;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class StoppedByInputGatesTest {

  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 12, 22);
  private static final HoldingMismatch MISMATCH =
      new HoldingMismatch(
          "IE00BFG1TM61",
          AS_OF_DATE.minusDays(1),
          new BigDecimal("4540420.61"),
          new BigDecimal("4586108.18"));

  @Test
  void aHoldingStopAfterAFailedRefresh_saysTheComparedRegisterWasNotRebuilt() {
    var refresh = CostBasisRefresh.failed("timeout");

    var noted = new StoppedByInputGates(TUV100, AS_OF_DATE, List.of(MISMATCH)).noting(refresh);

    assertThat(noted)
        .isEqualTo(
            new StoppedByInputGates(
                TUV100,
                AS_OF_DATE,
                List.of(
                    MISMATCH, new RegisterNotRefreshed(refresh.staleLedgerNote().orElseThrow()))));
  }

  @Test
  void
      aStopForSecuritiesSebNoLongerHoldsAfterAFailedRefresh_saysTheComparedRegisterWasNotRebuilt() {
    var refresh = CostBasisRefresh.lockNotTaken();
    var noSecurities = new NoReportSecurities(AS_OF_DATE.minusDays(1));

    var noted = new StoppedByInputGates(TUV100, AS_OF_DATE, List.of(noSecurities)).noting(refresh);

    assertThat(noted)
        .isEqualTo(
            new StoppedByInputGates(
                TUV100,
                AS_OF_DATE,
                List.of(
                    noSecurities,
                    new RegisterNotRefreshed(refresh.staleLedgerNote().orElseThrow()))));
  }

  @Test
  void theNoteReadBackFromTheStoredFailureIsTheOneTheOperatorWasShown() {
    var shown =
        new StoppedByInputGates(TUV100, AS_OF_DATE, List.of(MISMATCH))
            .noting(CostBasisRefresh.failed("timeout"))
            .gateFailures();

    var readBack =
        new StoppedByInputGates(TUV100, AS_OF_DATE, List.of(MISMATCH))
            .noting(CostBasisRefresh.failed("timeout")).gateFailurePayloads().stream()
                .map(GateFailure::fromPayload)
                .toList();

    assertThat(readBack).isEqualTo(shown);
  }

  @Test
  void aHoldingStopAfterTheRegisterWasRebuilt_staysAsItWas() {
    var stop = new StoppedByInputGates(TUV100, AS_OF_DATE, List.of(MISMATCH));

    assertThat(stop.noting(CostBasisRefresh.refreshed())).isEqualTo(stop);
  }

  @Test
  void aStopWithoutAHoldingDifference_staysAsItWasWhateverTheRefresh() {
    var stop = new StoppedByInputGates(TUV100, AS_OF_DATE, List.of(new NoR45Loaded(AS_OF_DATE)));

    assertThat(stop.noting(CostBasisRefresh.lockNotTaken())).isEqualTo(stop);
  }

  @Test
  void theNoteIsShownWithItsOwnKind() {
    var note = CostBasisRefresh.lockNotTaken().staleLedgerNote().orElseThrow();

    assertThat(GateFailure.of(new RegisterNotRefreshed(note)))
        .isEqualTo(
            new GateFailure(InputGateFailureKind.REGISTER_NOT_REFRESHED, note, java.util.Map.of()));
  }
}
