package ee.tuleva.onboarding.user.death;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.stream.Stream;

final class DeathDataCsv {

  static final String HEADER = "eesnimi;perenimi;isikukood;synni_kp;surma_kp";

  private static final String BYTE_ORDER_MARK = "\uFEFF";

  private DeathDataCsv() {}

  static String death(String personalCode, String dateOfDeath) {
    return "\"Test\";\"Isik\";\"" + personalCode + "\";\"1950-01-01\";\"" + dateOfDeath + "\"";
  }

  static InputStream deathData(String... rows) {
    return csv(HEADER, rows);
  }

  static InputStream csv(String header, String... rows) {
    var content =
        Stream.concat(Stream.of(BYTE_ORDER_MARK + header), Stream.of(rows))
            .collect(joining("\r\n", "", "\r\n"));
    return new ByteArrayInputStream(content.getBytes(UTF_8));
  }
}
