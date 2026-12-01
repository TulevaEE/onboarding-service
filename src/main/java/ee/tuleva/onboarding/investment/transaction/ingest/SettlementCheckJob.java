package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.calendar.Target2Calendar;
import ee.tuleva.onboarding.investment.event.RunOverdueSettlementRequested;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.ingest.OverdueSettlementDetector.OverdueLine;
import ee.tuleva.onboarding.investment.transaction.ingest.UnmatchedPendingTransactionFinder.InconsistentMatchedRow;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile({"production", "staging"})
@RequiredArgsConstructor
class SettlementCheckJob {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final List<TulevaFund> FUND_ORDER =
      List.of(TulevaFund.TUK75, TulevaFund.TUK00, TulevaFund.TUV100, TulevaFund.TKF100);

  @Value("${transaction-registry.settlement-check.scan-lookback-days:60}")
  private int scanLookbackDays = 60;

  private final Clock clock;
  private final PublicHolidays publicHolidays;
  private final Target2Calendar target2Calendar;
  private final TransactionOrderRepository orderRepository;
  private final InvestmentReportService reportService;
  private final SebPendingTransactionExtractor extractor;
  private final UnmatchedPendingTransactionFinder unmatchedFinder;
  private final SebClientNameToFundResolver fundResolver;
  private final OperationsNotificationService notificationService;
  private final OverdueSettlementDetector detector;

  @Value("${transaction-registry.settlement-check.registry-comparisons-enabled:false}")
  private final boolean registryComparisonsEnabled;

  @Scheduled(cron = "0 15 11 * * *", zone = TIMEZONE)
  @SchedulerLock(name = "SettlementCheckJob", lockAtMostFor = "10m", lockAtLeastFor = "1m")
  public void runScheduled() {
    LocalDate today = LocalDate.now(clock);
    RegistryComparisons comparisons = compareReportWithRegistry(today);
    if (!comparisons.fresh() && isClosedForEstonianBanksAndTarget2(today)) {
      log.info(
          "Settlement check skipped, no fresh SEB pending report on a day closed for Estonian"
              + " banks and TARGET2: today={}",
          today);
      return;
    }
    postDigest(today, comparisons);
  }

  void run() {
    LocalDate today = LocalDate.now(clock);
    postDigest(today, compareReportWithRegistry(today));
  }

  private boolean isClosedForEstonianBanksAndTarget2(LocalDate day) {
    return !publicHolidays.isWorkingDay(day) && !target2Calendar.isBusinessDay(day);
  }

  private void postDigest(LocalDate today, RegistryComparisons comparisons) {
    if (!registryComparisonsEnabled) {
      log.info(
          "Settlement check registry comparisons switched off, nothing sent: today={},"
              + " overdue={}, unmatched={}, inconsistent={}, fresh={}",
          today,
          comparisons.overdue().size(),
          comparisons.unmatched().size(),
          comparisons.inconsistent().size(),
          comparisons.fresh());
      return;
    }
    if (comparisons.isClean()) {
      log.info("Settlement check clean: today={}", today);
      return;
    }

    notificationService.sendMessage(buildMessage(today, comparisons), INVESTMENT);
    log.info(
        "Sent settlement check digest: today={}, overdue={}, unmatched={}, inconsistent={},"
            + " fresh={}",
        today,
        comparisons.overdue().size(),
        comparisons.unmatched().size(),
        comparisons.inconsistent().size(),
        comparisons.fresh());
  }

  private RegistryComparisons compareReportWithRegistry(LocalDate today) {
    var latestReport = reportService.getLatestReport(SEB, PENDING_TRANSACTIONS);
    boolean fresh = latestReport.map(report -> detector.isUsable(report, today)).orElse(false);
    LocalDate referenceDate = fresh ? latestReport.get().getReportDate() : today;
    if (!fresh) {
      log.warn("Falling back to wall-clock for overdue check: today={}", today);
    }

    List<SebPendingTransactionRow> rows = latestReport.map(extractor::extract).orElseGet(List::of);
    Set<UUID> reportClientRefs =
        rows.stream()
            .map(SebPendingTransactionRow::clientRef)
            .filter(Objects::nonNull)
            .collect(toSet());
    Set<String> reportOurRefs =
        rows.stream()
            .map(SebPendingTransactionRow::ourRef)
            .filter(Objects::nonNull)
            .collect(toSet());

    Instant since = today.minusDays(scanLookbackDays).atStartOfDay(TALLINN).toInstant();
    List<TransactionOrder> registryOrders =
        orderRepository.findByOrderStatusInAndOrderTimestampSince(List.of(SENT, EXECUTED), since);

    return new RegistryComparisons(
        fresh,
        detector.collectOverdue(
            referenceDate, fresh, reportClientRefs, reportOurRefs, registryOrders),
        fresh ? unmatchedFinder.collectUnmatched(latestReport.get()) : List.of(),
        fresh ? unmatchedFinder.collectInconsistent(latestReport.get()) : List.of());
  }

  private record RegistryComparisons(
      boolean fresh,
      List<OverdueLine> overdue,
      List<SebPendingTransactionRow> unmatched,
      List<InconsistentMatchedRow> inconsistent) {

    boolean isClean() {
      return fresh && overdue.isEmpty() && unmatched.isEmpty() && inconsistent.isEmpty();
    }
  }

  @EventListener(RunOverdueSettlementRequested.class)
  void onOverdueSettlementRequested() {
    run();
  }

  private String buildMessage(LocalDate today, RegistryComparisons comparisons) {
    Map<TulevaFund, List<OverdueLine>> overdueByFund =
        comparisons.overdue().stream()
            .collect(Collectors.groupingBy(line -> line.order().getFund()));
    Map<TulevaFund, List<SebPendingTransactionRow>> unmatchedByFund = new LinkedHashMap<>();
    List<SebPendingTransactionRow> unresolved = new ArrayList<>();
    for (SebPendingTransactionRow row : comparisons.unmatched()) {
      fundResolver
          .resolve(row.clientName())
          .ifPresentOrElse(
              fund -> unmatchedByFund.computeIfAbsent(fund, k -> new ArrayList<>()).add(row),
              () -> unresolved.add(row));
    }
    Map<TulevaFund, List<InconsistentMatchedRow>> inconsistentByFund =
        comparisons.inconsistent().stream()
            .collect(Collectors.groupingBy(entry -> entry.order().getFund()));

    StringBuilder message = new StringBuilder();
    message.append("⚠️ SEB arveldus- ja tehingukontroll – ").append(today);
    if (!comparisons.fresh()) {
      message.append(
          "\n\nHOIATUS: värske SEB ootel-tehingute raport puudub või on aegunud —"
              + " arveldatud staatust ei saa tuvastada, kõik hilinenud täidetud tellimused"
              + " on allpool loetletud.");
    }

    Set<TulevaFund> fundsToReport = new LinkedHashSet<>(FUND_ORDER);
    fundsToReport.addAll(overdueByFund.keySet());
    fundsToReport.addAll(unmatchedByFund.keySet());
    fundsToReport.addAll(inconsistentByFund.keySet());
    for (TulevaFund fund : fundsToReport) {
      appendFundBlock(
          message,
          fund.getCode(),
          unmatchedByFund.getOrDefault(fund, List.of()),
          overdueByFund.getOrDefault(fund, List.of()),
          inconsistentByFund.getOrDefault(fund, List.of()));
    }
    appendFundBlock(message, "Tundmatu fond / lahendamata", unresolved, List.of(), List.of());

    return message.toString();
  }

  private void appendFundBlock(
      StringBuilder message,
      String fundLabel,
      List<SebPendingTransactionRow> unmatched,
      List<OverdueLine> overdue,
      List<InconsistentMatchedRow> inconsistent) {
    if (unmatched.isEmpty() && overdue.isEmpty() && inconsistent.isEmpty()) {
      return;
    }
    message.append("\n\n").append(fundLabel);
    appendUnmatchedSection(message, unmatched);
    appendOverdueSection(message, overdue);
    appendInconsistentSection(message, inconsistent);
  }

  private void appendUnmatchedSection(
      StringBuilder message, List<SebPendingTransactionRow> unmatched) {
    if (unmatched.isEmpty()) {
      return;
    }
    message.append("\n  Matchimata tehingud (").append(unmatched.size()).append("):");
    for (SebPendingTransactionRow row : unmatched) {
      appendUnmatchedRow(message, row);
    }
  }

  private void appendUnmatchedRow(StringBuilder message, SebPendingTransactionRow row) {
    message
        .append("\n    - ISIN: ")
        .append(row.isin())
        .append(", kogus: ")
        .append(row.quantity())
        .append(", suund: ")
        .append(row.side())
        .append(", Our ref: ")
        .append(row.ourRef())
        .append(", kauplemiskuupäev: ")
        .append(tradeDate(row));
  }

  private void appendOverdueSection(StringBuilder message, List<OverdueLine> overdue) {
    if (overdue.isEmpty()) {
      return;
    }
    message.append("\n  Hilinenud arveldused (").append(overdue.size()).append("):");
    for (OverdueLine line : overdue) {
      appendOverdueLine(message, line);
    }
  }

  private void appendOverdueLine(StringBuilder message, OverdueLine line) {
    TransactionOrder order = line.order();
    String tag = line.status() == SENT ? "SAADETUD, täitmist pole" : "TÄIDETUD, arveldus hilinenud";
    message
        .append("\n    - [")
        .append(tag)
        .append("] Order ")
        .append(order.getId())
        .append(", ISIN: ")
        .append(order.getInstrumentIsin())
        .append(", saadetud: ")
        .append(order.getOrderTimestamp() == null ? "?" : orderDate(order.getOrderTimestamp()))
        .append(", tähtaeg: ")
        .append(line.deadline());
  }

  private void appendInconsistentSection(
      StringBuilder message, List<InconsistentMatchedRow> inconsistent) {
    if (inconsistent.isEmpty()) {
      return;
    }
    message.append("\n  Ebakõlalised vastavused (").append(inconsistent.size()).append("):");
    for (InconsistentMatchedRow entry : inconsistent) {
      appendInconsistentRow(message, entry);
    }
  }

  private void appendInconsistentRow(StringBuilder message, InconsistentMatchedRow entry) {
    message
        .append("\n    - Order ")
        .append(entry.order().getId())
        .append(", põhjus: ")
        .append(entry.reason())
        .append(", ISIN: ")
        .append(entry.row().isin())
        .append(", Our ref: ")
        .append(entry.row().ourRef())
        .append(", Client ref: ")
        .append(entry.row().clientRef());
  }

  private static @Nullable LocalDate tradeDate(SebPendingTransactionRow row) {
    return row.tradeDate() == null ? null : row.tradeDate().atZone(TALLINN).toLocalDate();
  }

  private static LocalDate orderDate(Instant orderTimestamp) {
    return orderTimestamp.atZone(TALLINN).toLocalDate();
  }
}
