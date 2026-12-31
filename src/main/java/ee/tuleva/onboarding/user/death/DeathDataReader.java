package ee.tuleva.onboarding.user.death;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.io.input.BOMInputStream;
import org.springframework.stereotype.Component;

@Slf4j
@Component
class DeathDataReader {

  private static final String PERSONAL_CODE = "isikukood";
  private static final String DATE_OF_DEATH = "surma_kp";
  private static final CSVFormat DEATH_DATA =
      CSVFormat.DEFAULT.builder().setDelimiter(';').setHeader().setSkipHeaderRecord(true).get();

  List<DateOfDeath> datesOfDeath(InputStream csv, Set<String> personalCodes) {
    try (var parser =
        DEATH_DATA.parse(
            new InputStreamReader(BOMInputStream.builder().setInputStream(csv).get(), UTF_8))) {
      requireDeathColumns(parser.getHeaderNames());
      var rows =
          parser.stream()
              .filter(row -> row.isSet(PERSONAL_CODE))
              .filter(row -> personalCodes.contains(row.get(PERSONAL_CODE)))
              .toList();
      var datesOfDeath = rows.stream().flatMap(row -> dateOfDeath(row).stream()).toList();
      if (datesOfDeath.size() < rows.size()) {
        log.warn(
            "Skipped death data rows without a date of death: skippedRows={}",
            rows.size() - datesOfDeath.size());
      }
      return datesOfDeath;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to read death data", e);
    }
  }

  private static Optional<DateOfDeath> dateOfDeath(CSVRecord row) {
    if (!row.isSet(DATE_OF_DEATH)) {
      return Optional.empty();
    }
    try {
      return Optional.of(
          new DateOfDeath(row.get(PERSONAL_CODE), LocalDate.parse(row.get(DATE_OF_DEATH))));
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
  }

  private static void requireDeathColumns(List<String> header) {
    if (!header.containsAll(List.of(PERSONAL_CODE, DATE_OF_DEATH))) {
      throw new IllegalStateException("Death data has no personal code or date of death column");
    }
  }
}
