package ee.tuleva.onboarding.investment.transaction.portfolio;

import static ee.tuleva.onboarding.investment.JobRunSchedule.COST_BASIS_CARRIED_TOTAL_REBUILD;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toSet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile({"production", "staging"})
@RequiredArgsConstructor
class CostBasisCarriedTotalRebuildSlot {

  static final LocalDate REBUILD_ON = LocalDate.of(2026, 12, 10);

  private final Clock clock;
  private final PortfolioCostBasisSelfHealJob selfHealJob;
  private final PortfolioCostBasisRepository repository;

  record FundRowChange(String fundIsin, int rowsBefore, int rowsAfter, long changedRows) {}

  private record LedgerRow(
      String instrumentIsin,
      LocalDate asOfDate,
      BigDecimal quantity,
      BigDecimal avgUnitCost,
      BigDecimal totalCost,
      BigDecimal deltaQuantity) {

    static LedgerRow of(PortfolioCostBasis row) {
      return new LedgerRow(
          row.getInstrumentIsin(),
          row.getAsOfDate(),
          row.getQuantity().stripTrailingZeros(),
          row.getAvgUnitCost().stripTrailingZeros(),
          row.getTotalCost().stripTrailingZeros(),
          row.getDeltaQuantity().stripTrailingZeros());
    }
  }

  @Scheduled(cron = COST_BASIS_CARRIED_TOTAL_REBUILD, zone = TIMEZONE)
  @SchedulerLock(
      name = "CostBasisCarriedTotalRebuild",
      lockAtMostFor = "PT1H",
      lockAtLeastFor = "PT5M")
  List<FundRowChange> rebuildFromTheBaselineWithTheCarriedTotal() {
    LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(TIMEZONE)));
    if (!today.equals(REBUILD_ON)) {
      log.info(
          "Cost-basis carried-total rebuild skipped: today={}, rebuildOn={}", today, REBUILD_ON);
      return List.of();
    }
    Map<String, Set<LedgerRow>> before = ledgerRowsByFund();
    try {
      selfHealJob.rebuildFromBaseline();
    } catch (RuntimeException rebuildFailure) {
      log.error("Cost-basis carried-total rebuild failed: error={}", rebuildFailure.getMessage());
      try {
        logChangesSince(before);
      } catch (RuntimeException readFailure) {
        rebuildFailure.addSuppressed(readFailure);
      }
      throw rebuildFailure;
    }
    return logChangesSince(before);
  }

  private List<FundRowChange> logChangesSince(Map<String, Set<LedgerRow>> before) {
    List<FundRowChange> changes = changesSince(before);
    changes.forEach(CostBasisCarriedTotalRebuildSlot::logChange);
    return changes;
  }

  private List<FundRowChange> changesSince(Map<String, Set<LedgerRow>> before) {
    Map<String, Set<LedgerRow>> after = ledgerRowsByFund();
    return Stream.concat(before.keySet().stream(), after.keySet().stream())
        .distinct()
        .sorted()
        .map(
            fundIsin -> {
              Set<LedgerRow> fundBefore = before.getOrDefault(fundIsin, Set.of());
              Set<LedgerRow> fundAfter = after.getOrDefault(fundIsin, Set.of());
              return new FundRowChange(
                  fundIsin,
                  fundBefore.size(),
                  fundAfter.size(),
                  fundAfter.stream().filter(row -> !fundBefore.contains(row)).count());
            })
        .toList();
  }

  private Map<String, Set<LedgerRow>> ledgerRowsByFund() {
    return repository.findAll().stream()
        .collect(groupingBy(PortfolioCostBasis::getFundIsin, mapping(LedgerRow::of, toSet())));
  }

  private static void logChange(FundRowChange change) {
    log.info(
        "Cost-basis carried-total rebuild: fundIsin={}, rowsBefore={}, rowsAfter={}, changedRows={}",
        change.fundIsin(),
        change.rowsBefore(),
        change.rowsAfter(),
        change.changedRows());
  }
}
