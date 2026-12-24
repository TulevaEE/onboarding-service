package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict;
import java.util.List;

public record OfficialValuesCheckResponse(
    long id, Verdict verdict, List<Reason> reasons, List<Difference> differences) {

  static OfficialValuesCheckResponse of(StoredCheck check) {
    return new OfficialValuesCheckResponse(
        check.id(), check.verdict(), check.reasons(), check.differences());
  }
}
