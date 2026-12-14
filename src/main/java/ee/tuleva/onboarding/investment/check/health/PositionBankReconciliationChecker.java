package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.REGISTRAR_MONEY;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.TRADE_SETTLEMENT;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.POSITION_BANK_RECONCILIATION_THRESHOLD;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.BankStatementBalances;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.fund.FundNavValues;
import ee.tuleva.onboarding.fund.FundNavValues.NavPoint;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.ledger.RegistrarCashFlowRepository;
import ee.tuleva.onboarding.ledger.TradeSettlementBooking;
import ee.tuleva.onboarding.ledger.TradeSettlementBookings;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class PositionBankReconciliationChecker {

  private final RegistrarCashFlowRepository registrarCashFlows;
  private final TradeSettlementBookings tradeSettlements;
  private final FundNavValues fundNavValues;
  private final InvestmentParameterRepository investmentParameters;
  private final PublicHolidays publicHolidays;
  private final BankAccounts bankAccounts;
  private final BankStatementBalances bankStatementBalances;

  List<HealthCheckFinding> check(
      TulevaFund fund,
      LocalDate navDate,
      List<FundPosition> positions,
      List<FundPosition> previousPositions,
      OpenTradeChanges tradeChanges) {
    if (fund.isSavingsFund()) {
      return List.of();
    }
    var precedingNavDay = publicHolidays.previousWorkingDay(navDate);
    try {
      var account = BankAccounts.investmentAccountAmong(bankAccounts.findAll(fund), fund);
      if (account.isEmpty()) {
        return List.of();
      }
      var threshold =
          investmentParameters.findLatestValueIfPresent(
              POSITION_BANK_RECONCILIATION_THRESHOLD, navDate);
      var missingInput =
          missingInput(
              account.get(), threshold, navDate, precedingNavDay, positions, previousPositions);
      if (missingInput.isPresent()) {
        return notRunForBoth(fund, missingInput.get());
      }
      return reconcile(
          new ReconciliationDay(
              fund,
              navDate,
              precedingNavDay,
              positions,
              previousPositions,
              threshold.orElseThrow()),
          tradeChanges);
    } catch (RuntimeException e) {
      log.error(
          "Position report not reconciled with the bank: fund={}, navDate={}", fund, navDate, e);
      return notRunForBoth(fund, couldNotBeRead(navDate));
    }
  }

  private Optional<String> missingInput(
      BankAccount account,
      Optional<BigDecimal> threshold,
      LocalDate navDate,
      LocalDate precedingNavDay,
      List<FundPosition> positions,
      List<FundPosition> previousPositions) {
    if (previousPositions.isEmpty()) {
      return Optional.of(
          "No position report for the preceding NAV day %s".formatted(precedingNavDay));
    }
    var previousReportDay = previousPositions.getFirst().getNavDate();
    if (!precedingNavDay.equals(previousReportDay)) {
      return Optional.of(
          "No position report for the preceding NAV day %s (the report before is for %s)"
              .formatted(precedingNavDay, previousReportDay));
    }
    if (PositionTotals.aum(positions).signum() <= 0) {
      return Optional.of("No net assets in the position report for %s".formatted(navDate));
    }
    if (bankStatementBalances.closingBalance(account, navDate).isEmpty()) {
      return Optional.of(withoutADayClosingBalance(account, navDate));
    }
    if (!hasADayClosingBalanceForEveryDay(account, precedingNavDay.plusDays(1), navDate)) {
      return Optional.of(
          "No complete bank statement for every day from %s to %s"
              .formatted(precedingNavDay.plusDays(1), navDate));
    }
    if (threshold.isEmpty()) {
      return Optional.of("No reconciliation threshold in force on %s".formatted(navDate));
    }
    return Optional.empty();
  }

  private boolean hasADayClosingBalanceForEveryDay(
      BankAccount account, LocalDate from, LocalDate to) {
    return from.datesUntil(to)
        .allMatch(day -> bankStatementBalances.closingBalance(account, day).isPresent());
  }

  private String withoutADayClosingBalance(BankAccount account, LocalDate navDate) {
    if (bankStatementBalances.isInsideAStatementClosingLater(account, navDate)) {
      return ("%s is inside a catch-up bank statement that is not complete or whose bookings do"
              + " not add up day by day")
          .formatted(navDate);
    }
    return "No bank statement for %s".formatted(navDate);
  }

  private List<HealthCheckFinding> reconcile(ReconciliationDay day, OpenTradeChanges tradeChanges) {
    var findings = new ArrayList<HealthCheckFinding>();
    findings.addAll(guarded(day, REGISTRAR_MONEY, () -> registrarMoney(day)));
    findings.addAll(
        guarded(
            day,
            TRADE_SETTLEMENT,
            () ->
                TradeSettlementReconciliation.findings(
                    day, tradeChanges, () -> settledCash(day), () -> entriesStillInSuspense(day))));
    return findings;
  }

  private List<HealthCheckFinding> guarded(
      ReconciliationDay day, HealthCheckType type, Supplier<List<HealthCheckFinding>> step) {
    try {
      return step.get();
    } catch (RuntimeException e) {
      log.error(
          "Position report not reconciled with the bank: fund={}, navDate={}, check={}",
          day.fund(),
          day.navDate(),
          type,
          e);
      return List.of(
          new HealthCheckFinding(day.fund(), type, NOT_RUN, couldNotBeRead(day.navDate())));
    }
  }

  private List<HealthCheckFinding> registrarMoney(ReconciliationDay day) {
    var nav =
        fundNavValues
            .latestValueOnOrBefore(day.fund().getIsin(), day.precedingNavDay())
            .filter(point -> point.date().equals(day.precedingNavDay()))
            .map(NavPoint::value);
    if (nav.isEmpty()) {
      return List.of(
          new HealthCheckFinding(
              day.fund(),
              REGISTRAR_MONEY,
              NOT_RUN,
              "No published NAV for %s".formatted(day.precedingNavDay())));
    }
    return RegistrarMoneyReconciliation.findings(
        day,
        nav.get(),
        registrarCashFlows.findContributions(
            day.fund(), day.precedingNavDay().plusDays(1), day.navDate()),
        registrarCashFlows.findPayouts(
            day.fund(), day.precedingNavDay().plusDays(1), day.navDate()),
        () -> entriesStillInSuspense(day));
  }

  private int entriesStillInSuspense(ReconciliationDay day) {
    return registrarCashFlows.countEntriesStillInSuspense(
        day.fund(), day.precedingNavDay().plusDays(1), day.navDate());
  }

  private BigDecimal settledCash(ReconciliationDay day) {
    return tradeSettlements
        .bookedFor(day.fund(), day.precedingNavDay().plusDays(1), day.navDate())
        .stream()
        .map(TradeSettlementBooking::cashAmount)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }

  private static String couldNotBeRead(LocalDate navDate) {
    return "Inputs for %s could not be read".formatted(navDate);
  }

  private static List<HealthCheckFinding> notRunForBoth(TulevaFund fund, String reason) {
    return List.of(
        new HealthCheckFinding(fund, REGISTRAR_MONEY, NOT_RUN, reason),
        new HealthCheckFinding(fund, TRADE_SETTLEMENT, NOT_RUN, reason));
  }
}
