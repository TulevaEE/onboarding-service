package ee.tuleva.onboarding.investment.epis.parser;

import static java.util.Arrays.stream;

import java.util.List;
import java.util.Map;

public record EpisCsv(
    List<String> preHeaderLines,
    List<String> headers,
    List<Map<String, String>> rows,
    EpisNumberFormat numberFormat) {

  public boolean hasColumn(String... keywords) {
    return stream(keywords)
        .map(EpisCsvParser::normalize)
        .anyMatch(keyword -> headers.stream().anyMatch(header -> header.contains(keyword)));
  }
}
