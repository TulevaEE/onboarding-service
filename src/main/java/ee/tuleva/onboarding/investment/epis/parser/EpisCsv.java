package ee.tuleva.onboarding.investment.epis.parser;

import static java.util.Arrays.stream;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record EpisCsv(
    List<String> preHeaderLines, List<String> headers, List<Map<String, String>> rows) {

  public boolean hasColumn(String... keywords) {
    return !columnsNamed(keywords).isEmpty();
  }

  public EpisNumberFormat numberFormatOf(String... numericColumnKeywords) {
    List<String> columns = columnsNamed(numericColumnKeywords);
    return EpisNumberFormat.of(
        rows.stream()
            .flatMap(row -> columns.stream().map(row::get))
            .filter(Objects::nonNull)
            .toList());
  }

  private List<String> columnsNamed(String... keywords) {
    List<String> normalized = stream(keywords).map(EpisCsvParser::normalize).toList();
    return headers.stream()
        .filter(header -> normalized.stream().anyMatch(header::contains))
        .distinct()
        .toList();
  }
}
