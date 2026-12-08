package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRADE_PREP_RESERVE_SOFT_BAND;

import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class DraftCashAfterTrades {

  private final FundLimitRepository fundLimitRepository;
  private final InvestmentParameterRepository parameterRepository;

  CashAfterTradesCheck.Outcome check(PreTradeDraft draft, ProjectedPortfolio portfolio) {
    FundLimit limit =
        fundLimitRepository
            .findLatestByFundAsOf(draft.fund(), draft.asOfDate())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "No fund limit: fund=%s, asOfDate=%s"
                            .formatted(draft.fund(), draft.asOfDate())));
    return CashAfterTradesCheck.check(
        portfolio,
        limit,
        parameterRepository
            .findLatestValueIfPresent(TRADE_PREP_RESERVE_SOFT_BAND, draft.asOfDate())
            .orElse(null));
  }
}
