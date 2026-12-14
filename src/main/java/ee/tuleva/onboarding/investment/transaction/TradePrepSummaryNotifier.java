package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CommandStatus.CALCULATED;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.CommandOutcome.NoTrades;
import ee.tuleva.onboarding.investment.transaction.CommandOutcome.StoppedByInputGates;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.Drafted;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.Failed;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.FundReport;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.Stopped;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class TradePrepSummaryNotifier {

  private final OperationsNotificationService notificationService;
  private final TransactionCommandRepository commandRepository;
  private final TransactionAuditEventRepository auditEventRepository;

  @Value(TradePageLink.URL_PROPERTY)
  private final @Nullable String tradePageUrl;

  void notifyReady(List<PreparedFund> prepared) {
    prepared.stream()
        .collect(groupingBy(PreparedFund::asOfDate, LinkedHashMap::new, toList()))
        .forEach(this::send);
  }

  void notifyReady(List<PreparedFund> prepared, Actor startedBy) {
    if (!theDashboardPostsItsOwnSummaryOfTheVersion(startedBy)
        || theDashboardCannotShowWhyACalculationFailed(prepared)) {
      notifyReady(prepared);
    }
  }

  private static boolean theDashboardPostsItsOwnSummaryOfTheVersion(Actor startedBy) {
    return startedBy instanceof StatementOperator;
  }

  private static boolean theDashboardCannotShowWhyACalculationFailed(List<PreparedFund> prepared) {
    return prepared.stream()
        .map(PreparedFund::outcome)
        .anyMatch(CommandOutcome.ProcessingThrew.class::isInstance);
  }

  private void send(LocalDate asOfDate, List<PreparedFund> prepared) {
    try {
      TradePrepSummary summary =
          new TradePrepSummary(
              asOfDate,
              version(asOfDate, prepared),
              prepared.stream().map(this::report).toList(),
              Optional.ofNullable(tradePageUrl));
      if (summary.hasAnythingToReport()) {
        notificationService.sendMessage(summary.text(), INVESTMENT);
      }
    } catch (RuntimeException e) {
      log.error(
          "Trade prep summary notification failed: asOfDate={}, commandIds={}",
          asOfDate,
          prepared.stream().map(fund -> fund.command().getId()).toList(),
          e);
    }
  }

  private long version(LocalDate asOfDate, List<PreparedFund> prepared) {
    return prepared.stream()
        .mapToLong(
            fund ->
                commandRepository.countByFundAndAsOfDateAndStatus(
                    fund.command().getFund(), asOfDate, CALCULATED))
        .max()
        .orElseThrow();
  }

  private FundReport report(PreparedFund prepared) {
    TransactionCommand command = prepared.command();
    return switch (prepared.outcome()) {
      case ProcessCommandResult result -> drafted(command, result);
      case NoTrades noTrades ->
          new TradePrepSummary.NoTrades(command.getFund(), noTrades.suggestion());
      case StoppedByInputGates ignored -> new Stopped(command.getFund());
      case CommandOutcome.Failed _, CommandOutcome.ProcessingThrew _ ->
          new Failed(command.getFund(), command.getErrorMessage());
    };
  }

  private Drafted drafted(TransactionCommand command, ProcessCommandResult result) {
    @Nullable Map<String, Object> snapshot =
        TransactionAuditEvent.calculationSnapshotIn(
            auditEventRepository.findByBatchIdOrderByCreatedAt(result.batch().getId()));
    return new Drafted(
        command.getFund(),
        requireNonNull(command.getMode()),
        command.getSuggestedMode(),
        result.orders(),
        PreTradeCheckResult.distanceRecordedIn(snapshot).orElse(null),
        PreTradeCheckResult.recordedIn(snapshot));
  }

  record PreparedFund(TransactionCommand command, CommandOutcome outcome) {

    static List<StoppedByInputGates> stopsAmong(List<PreparedFund> prepared) {
      return prepared.stream()
          .map(PreparedFund::outcome)
          .filter(StoppedByInputGates.class::isInstance)
          .map(StoppedByInputGates.class::cast)
          .toList();
    }

    LocalDate asOfDate() {
      return command.getAsOfDate();
    }
  }
}
