package ee.tuleva.onboarding.user.death;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.stream.Stream;

final class DeathDataCsv {

  private static final String HEADER = "eesnimi;perenimi;isikukood;synni_kp;surma_kp";

  private static final String BYTE_ORDER_MARK = "\uFEFF";

  private DeathDataCsv() {}

  static String death(String personalCode, String dateOfDeath) {
    return Stream.of("Test", "Isik", personalCode, "1950-01-01", dateOfDeath)
        .map(value -> '"' + value + '"')
        .collect(joining(";"));
  }

  static InputStream deathData(String... rows) {
    return file(Stream.concat(Stream.of(HEADER), Stream.of(rows)));
  }

  static InputStream csv(String lines) {
    return file(lines.lines());
  }

  private static InputStream file(Stream<String> lines) {
    var content = lines.collect(joining("\r\n", BYTE_ORDER_MARK, "\r\n"));
    return new ByteArrayInputStream(content.getBytes(UTF_8));
  }
}
