package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.GuardedChecks.attempted;
import static ee.tuleva.onboarding.investment.transaction.GuardedChecks.guarded;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DISTANCE_FROM_MODEL;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DUPLICATES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.LIMITS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.ORDER_SIZE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.SETTLEMENT_TIMING;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.VENUE_AND_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ETF_ORDER_TYPE;

import ee.tuleva.onboarding.investment.check.limit.RecordedOwnershipBasis;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class PreTradeChecks {

  private final DraftDistanceFromModel distanceFromModel;
  private final DraftCashAfterTrades cashAfterTrades;
  private final DraftSettlementTiming settlementTiming;
  private final RecordedOwnershipBasis recordedOwnershipBasis;
  private final OrderDuplicates orderDuplicates;

  PreTradeCheckResult onTheDraft(PreTradeDraft draft) {
    List<TransactionOrder> orders = draft.calculated().orders();
    ProjectedPortfolio portfolio = ProjectedPortfolio.of(draft.input(), orders);
    List<PreTradeFinding> findings = new ArrayList<>();
    Optional<ModelDistanceCheck.Outcome> distance =
        attempted(DISTANCE_FROM_MODEL, () -> distanceFromModel.check(draft, portfolio), findings);
    distance.ifPresent(outcome -> findings.addAll(outcome.findings()));
    findings.addAll(
        guarded(
            LIMITS,
            () ->
                ProjectedLimitsCheck.check(
                    portfolio,
                    orders,
                    draft.input().positionLimits(),
                    recordedOwnershipBasis.asOf(draft.fund(), draft.asOfDate()))));
    Optional<CashAfterTradesCheck.Outcome> cash =
        attempted(CASH_AFTER_TRADES, () -> cashAfterTrades.check(draft, portfolio), findings);
    cash.ifPresent(outcome -> findings.add(outcome.finding()));
    findings.addAll(
        guarded(
            SETTLEMENT_TIMING,
            () ->
                settlementTiming.check(
                    draft.fund(),
                    orders,
                    cash.map(CashAfterTradesCheck.Outcome::cash).map(CashAfterTrades::amount))));
    findings.addAll(
        guarded(
            ORDER_SIZE,
            () ->
                OrderSizeCheck.check(
                    orders,
                    draft.input().minTransactionThreshold(),
                    draft.calculated().priceResolutions())));
    findings.addAll(
        guarded(
            VENUE_AND_ORDER_TYPE,
            () ->
                Stream.concat(
                        OrderVenueCheck.venues(
                            orders, draft.modelInput().orderVenues(), draft.input().orderVenues())
                            .stream(),
                        OrderVenueCheck.orderTypes(orders).stream())
                    .toList()));
    findings.addAll(guarded(DUPLICATES, () -> orderDuplicates.of(draft.batch(), orders)));
    return new PreTradeCheckResult(
        findings,
        distance.map(ModelDistanceCheck.Outcome::distance).orElse(null),
        cash.map(CashAfterTradesCheck.Outcome::cash).orElse(null));
  }

  static boolean checkedAgainBeforeConfirmation(PreTradeFinding finding) {
    return finding.check() == DUPLICATES
        || finding.check() == SETTLEMENT_TIMING
        || finding.kind() == ETF_ORDER_TYPE;
  }
}
