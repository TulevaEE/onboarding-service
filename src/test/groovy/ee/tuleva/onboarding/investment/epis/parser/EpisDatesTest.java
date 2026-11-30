package ee.tuleva.onboarding.investment.epis.parser;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EpisDatesTest {

  @Test
  void findsTheDateInALine() {
    assertThat(EpisDates.findDate("Tehtud: 12.06.2026 09:32:36"))
        .isEqualTo(LocalDate.of(2026, 6, 12));
  }

  @ParameterizedTest
  @ValueSource(strings = {"31.02.2026", "00.06.2026", "15.13.2026", "2026-06-11"})
  void findsNoDateWhereTheLineHoldsNoRealOne(String line) {
    assertThat(EpisDates.findDate(line)).isNull();
  }
}
