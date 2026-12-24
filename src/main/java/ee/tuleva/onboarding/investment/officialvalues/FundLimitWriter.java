package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Written;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FundLimitWriter {

  private final FundLimitRepository fundLimits;

  Written write(StoredCheck check) {
    return DocumentRows.read(check.documentRows(), DocumentFundLimit::of).values().stream()
        .map(limit -> write(limit, check.id()))
        .reduce(Written.NOTHING, Written::plus);
  }

  private Written write(DocumentFundLimit limit, long checkId) {
    return fundLimits
        .findByFundAndEffectiveDate(limit.fund(), limit.effectiveDate())
        .map(stored -> link(stored, checkId))
        .orElseGet(() -> insert(limit, checkId));
  }

  private Written link(FundLimit stored, long checkId) {
    if (stored.getOfficialValuesCheckId() == null) {
      stored.setOfficialValuesCheckId(checkId);
      fundLimits.save(stored);
    }
    return new Written(0, 1);
  }

  private Written insert(DocumentFundLimit limit, long checkId) {
    fundLimits.save(
        FundLimit.builder()
            .fund(limit.fund())
            .effectiveDate(limit.effectiveDate())
            .reserveSoft(limit.reserveSoft())
            .reserveHard(limit.reserveHard())
            .minTransaction(limit.minTransaction())
            .maxFreeCash(maxFreeCashInForce(limit))
            .officialValuesCheckId(checkId)
            .build());
    return new Written(1, 0);
  }

  private @Nullable BigDecimal maxFreeCashInForce(DocumentFundLimit limit) {
    return fundLimits
        .findLatestByFundAsOf(limit.fund(), limit.effectiveDate())
        .map(FundLimit::getMaxFreeCash)
        .orElse(null);
  }
}
