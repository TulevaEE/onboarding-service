package ee.tuleva.onboarding.investment.officialvalues;

import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

record StoredCheck(
    long id,
    String document,
    String commit,
    @Nullable String version,
    @Nullable LocalDate effectiveFrom,
    @Nullable String pr,
    @Nullable String protokoll,
    OfficialValueKind kind,
    Verdict verdict,
    List<Reason> reasons,
    List<Difference> differences,
    List<Map<String, String>> documentRows,
    String actor,
    String statementKeyId,
    String statementId,
    Instant receivedAt) {

  OfficialValuesCheckRequest asRequest() {
    return OfficialValuesCheckRequest.parsed(
        document, commit, version, effectiveFrom, pr, protokoll, kind, documentRows);
  }

  /** Read as the checker reads them, so a padded fund code names the same fund. */
  Set<TulevaFund> funds() {
    return IntStream.range(0, documentRows.size())
        .mapToObj(index -> new DocumentRow(index + 1, documentRows.get(index)).fund())
        .collect(toSet());
  }

  boolean isWorthPosting() {
    return verdict == Verdict.INVALID
        || differences.stream().anyMatch(this::isOnWhatTheDocumentNames);
  }

  private boolean isOnWhatTheDocumentNames(Difference difference) {
    String fund = difference.fund().name();
    String isin = difference.isin();
    return documentRows.stream()
        .anyMatch(
            row -> fund.equals(row.get("fund")) && (isin == null || isin.equals(row.get("isin"))));
  }
}
