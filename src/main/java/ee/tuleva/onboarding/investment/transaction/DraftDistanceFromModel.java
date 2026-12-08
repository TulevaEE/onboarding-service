package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.MODEL_REBALANCE_TOLERANCE;

import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindow;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindows;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class DraftDistanceFromModel {

  private final InvestmentParameterRepository parameterRepository;
  private final RebalanceWindows rebalanceWindows;

  ModelDistanceCheck.Outcome check(PreTradeDraft draft, ProjectedPortfolio portfolio) {
    return ModelDistanceCheck.check(
        portfolio,
        new ModelDistanceCheck.Context(
            draft.modelInput().modelWeights(),
            draft.input().cashBuffer(),
            draft.result(),
            draft.calculated().orders(),
            draft.command().getExcludeIsins(),
            draft.calculated().droppedSales(),
            parameterRepository
                .findLatestValueIfPresent(MODEL_REBALANCE_TOLERANCE, draft.asOfDate())
                .orElse(null),
            rebalanceWindows
                .current(draft.fund(), draft.asOfDate())
                .filter(window -> !window.closed())
                .map(DraftDistanceFromModel::deadline)
                .orElse(null)));
  }

  private static String deadline(RebalanceWindow window) {
    return "%d days to the sisekord 4 p 2.6.1 deadline %s for the model of %s"
        .formatted(window.daysUntilDeadline(), window.deadline(), window.modelEffectiveDate());
  }
}
