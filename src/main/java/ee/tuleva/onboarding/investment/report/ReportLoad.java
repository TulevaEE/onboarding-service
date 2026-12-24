package ee.tuleva.onboarding.investment.report;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public record ReportLoad(LoadSource source, Instant loadedAt, @Nullable LocalDate dataDate) {

  private static final String SOURCE_KIND = "sourceKind";
  private static final String SOURCE_NAME = "sourceName";
  private static final String LOADED_AT = "loadedAt";
  private static final String DATA_DATE = "dataDate";

  Map<String, Object> asMetadata() {
    Map<String, Object> metadata = new HashMap<>();
    metadata.put(SOURCE_KIND, source.kind().name());
    metadata.put(SOURCE_NAME, source.name());
    metadata.put(LOADED_AT, loadedAt.toString());
    metadata.put(DATA_DATE, dataDate == null ? null : dataDate.toString());
    return metadata;
  }

  static Optional<ReportLoad> from(Map<String, Object> metadata) {
    Object kind = metadata.get(SOURCE_KIND);
    Object name = metadata.get(SOURCE_NAME);
    Object loadedAt = metadata.get(LOADED_AT);
    if (kind == null || name == null || loadedAt == null) {
      return Optional.empty();
    }
    Object dataDate = metadata.get(DATA_DATE);
    return Optional.of(
        new ReportLoad(
            new LoadSource(SourceKind.valueOf(kind.toString()), name.toString()),
            Instant.parse(loadedAt.toString()),
            dataDate == null ? null : LocalDate.parse(dataDate.toString())));
  }
}
