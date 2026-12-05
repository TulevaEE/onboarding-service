package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

record StoredCheck(
    long id,
    String document,
    String commit,
    String version,
    LocalDate effectiveFrom,
    @Nullable String pr,
    @Nullable String protokoll,
    OfficialValueKind kind,
    Verdict verdict,
    List<Reason> reasons,
    List<Difference> differences,
    String actor,
    String statementKeyId,
    String statementId,
    Instant receivedAt) {

  boolean isWorthPosting() {
    return verdict == Verdict.INVALID || !differences.isEmpty();
  }
}
