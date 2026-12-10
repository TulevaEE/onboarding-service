package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Written;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ModelPortfolioWriter {

  private final ModelPortfolioAllocationRepository allocations;

  Written write(StoredCheck check) {
    return DocumentRows.read(check.documentRows(), DocumentAllocation::of).values().stream()
        .map(row -> write(row, check.id()))
        .reduce(Written.NOTHING, Written::plus);
  }

  private Written write(DocumentAllocation row, long checkId) {
    List<ModelPortfolioAllocation> onTheDate =
        allocations.findByFundAndEffectiveDate(row.fund(), row.effectiveDate());
    return onTheDate.stream()
        .filter(stored -> row.isin().equals(stored.getIsin()))
        .findFirst()
        .map(stored -> link(stored, checkId))
        .orElseGet(() -> insert(row, checkId));
  }

  private Written link(ModelPortfolioAllocation stored, long checkId) {
    if (stored.getOfficialValuesCheckId() == null) {
      stored.setOfficialValuesCheckId(checkId);
      allocations.save(stored);
    }
    return new Written(0, 1);
  }

  private Written insert(DocumentAllocation row, long checkId) {
    allocations.save(
        ModelPortfolioAllocation.builder()
            .fund(row.fund())
            .isin(row.isin())
            .effectiveDate(row.effectiveDate())
            .weight(row.weight())
            .officialValuesCheckId(checkId)
            .build());
    return new Written(1, 0);
  }
}
