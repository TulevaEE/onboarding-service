package ee.tuleva.onboarding.investment.event.trigger;

import static ee.tuleva.onboarding.investment.event.trigger.RerunnableJob.Locking.HELD_BY_THE_RERUN;
import static ee.tuleva.onboarding.investment.event.trigger.RerunnableJob.Locking.TAKEN_BY_THE_JOB;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.event.RunLimitCheckRequested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RerunnableJobsTest {

  @Test
  void onlyTheIdempotentChecksImportsAndRecalculationsMayBeRerunFromTheDashboard() {
    assertThat(RerunnableJobs.ALLOWED.keySet())
        .containsExactlyInAnyOrder(
            "ReportImportJob",
            "FundPositionImportJob",
            "FeeAccrualPositionSyncJob",
            "LimitCheckJob",
            "OwnershipLimitCheckJob",
            "FeeCheckJob",
            "FeeSettlementCheckJob",
            "TrackingDifferenceJob",
            "TdAttributionJob",
            "OcfCalculationJob",
            "InstrumentFeeRateJob",
            "InstrumentFeeAccrualJob",
            "RiskIndicatorJob",
            "KidCalculationJob",
            "PortfolioCostBasisJob",
            "PortfolioCostBasisSelfHealJob",
            "PortfolioReconciliationJob",
            "SebPendingTransactionReconciliationJob",
            "SebTradeListingCheckJob",
            "SettlementFromBankJob",
            "SettlementCheckJob",
            "PevaRavaPhaseUpdateJob",
            "PevaRavaFlowRecalcJob",
            "R16FlowRecalcJob");
  }

  @Test
  void everyRerunnableJobStartsThroughTheEventItsManualTriggerAlreadyPublishes() {
    assertThat(JobTriggerPoller.EVENTS.keySet()).containsAll(RerunnableJobs.ALLOWED.keySet());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "TransactionCommandJob",
        "OverdueSettlementJob",
        "LimitCheckBackfillJob",
        "PortfolioCostBasisRebuildFromBaselineJob",
        "SebPendingTransactionReconciliationBackfillJob",
        "NoSuchJob"
      })
  void aJobOffTheAllowlistIsNotRerunnable(String jobName) {
    assertThat(RerunnableJobs.named(jobName)).isEmpty();
  }

  @Test
  void aRerunnableJobPublishesItsManualTriggersEvent() {
    assertThat(RerunnableJobs.named("LimitCheckJob").orElseThrow().event())
        .isEqualTo(new RunLimitCheckRequested());
  }

  @Test
  void aJobWithoutItsOwnLockRunsUnderTheLockItsScheduledRunTakes() {
    assertThat(RerunnableJobs.named("ReportImportJob"))
        .contains(new RerunnableJob("ReportImportJob", "ReportImportJob", HELD_BY_THE_RERUN));
    assertThat(RerunnableJobs.named("TdAttributionJob"))
        .contains(
            new RerunnableJob("TdAttributionJob", "PeriodicTdAttributionJob", HELD_BY_THE_RERUN));
  }

  @Test
  void aJobThatLocksItselfIsOnlyCheckedForARunningRunBeforeItStarts() {
    assertThat(RerunnableJobs.named("SebTradeListingCheckJob"))
        .contains(
            new RerunnableJob(
                "SebTradeListingCheckJob",
                "SebPendingTransactionReconciliationJob",
                TAKEN_BY_THE_JOB));
  }
}
