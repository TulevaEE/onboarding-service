package ee.tuleva.onboarding.investment.event.trigger;

import static ee.tuleva.onboarding.investment.event.trigger.RerunnableJob.Locking.HELD_BY_THE_RERUN;
import static ee.tuleva.onboarding.investment.event.trigger.RerunnableJob.Locking.TAKEN_BY_THE_JOB;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toUnmodifiableMap;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

final class RerunnableJobs {

  private static final String SEB_RECONCILIATION_LOCK = "SebPendingTransactionReconciliationJob";

  static final Map<String, RerunnableJob> ALLOWED =
      Stream.of(
              underItsScheduledLock("ReportImportJob"),
              underItsScheduledLock("FundPositionImportJob"),
              underItsScheduledLock("FeeAccrualPositionSyncJob"),
              underItsScheduledLock("LimitCheckJob"),
              underItsScheduledLock("OwnershipLimitCheckJob"),
              underItsScheduledLock("FeeCheckJob"),
              underItsScheduledLock("FeeSettlementCheckJob"),
              underItsScheduledLock("TrackingDifferenceJob"),
              new RerunnableJob("TdAttributionJob", "PeriodicTdAttributionJob", HELD_BY_THE_RERUN),
              underItsScheduledLock("OcfCalculationJob"),
              underItsScheduledLock("InstrumentFeeRateJob"),
              underItsScheduledLock("PortfolioCostBasisJob"),
              underItsScheduledLock("PortfolioReconciliationJob"),
              underItsScheduledLock("SettlementCheckJob"),
              underItsScheduledLock("PevaRavaPhaseUpdateJob"),
              underItsScheduledLock("PevaRavaFlowRecalcJob"),
              underItsScheduledLock("R16FlowRecalcJob"),
              lockingItself("InstrumentFeeAccrualJob"),
              lockingItself("RiskIndicatorJob"),
              lockingItself("KidCalculationJob"),
              lockingItself("PortfolioCostBasisSelfHealJob"),
              lockingItself(SEB_RECONCILIATION_LOCK),
              new RerunnableJob(
                  "SebTradeListingCheckJob", SEB_RECONCILIATION_LOCK, TAKEN_BY_THE_JOB),
              new RerunnableJob("SettlementFromBankJob", SEB_RECONCILIATION_LOCK, TAKEN_BY_THE_JOB))
          .collect(toUnmodifiableMap(RerunnableJob::name, identity()));

  private RerunnableJobs() {}

  static Optional<RerunnableJob> named(String jobName) {
    return Optional.ofNullable(ALLOWED.get(jobName));
  }

  private static RerunnableJob underItsScheduledLock(String jobName) {
    return new RerunnableJob(jobName, jobName, HELD_BY_THE_RERUN);
  }

  private static RerunnableJob lockingItself(String jobName) {
    return new RerunnableJob(jobName, jobName, TAKEN_BY_THE_JOB);
  }
}
