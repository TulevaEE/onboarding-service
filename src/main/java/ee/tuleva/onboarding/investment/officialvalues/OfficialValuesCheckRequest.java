package ee.tuleva.onboarding.investment.officialvalues;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record OfficialValuesCheckRequest(
    @NotBlank String document,
    @NotBlank String commit,
    @Nullable String version,
    @Nullable LocalDate effectiveFrom,
    @Nullable String pr,
    @Nullable String protokoll,
    @NotNull OfficialValueKind kind,
    @NotNull List<Map<String, String>> rows,
    @Nullable String parseError) {

  static OfficialValuesCheckRequest parsed(
      String document,
      String commit,
      @Nullable String version,
      @Nullable LocalDate effectiveFrom,
      @Nullable String pr,
      @Nullable String protokoll,
      OfficialValueKind kind,
      List<Map<String, String>> rows) {
    return new OfficialValuesCheckRequest(
        document, commit, version, effectiveFrom, pr, protokoll, kind, rows, null);
  }

  @AssertTrue
  boolean isVersionedOrUnparseable() {
    return isUnparseable() || (version != null && !version.isBlank() && effectiveFrom != null);
  }

  boolean isUnparseable() {
    return parseError != null && !parseError.isBlank();
  }

  LocalDate requireEffectiveFrom() {
    if (effectiveFrom == null) {
      throw new IllegalStateException(
          "Official values without an effective date: document=" + document);
    }
    return effectiveFrom;
  }
}
