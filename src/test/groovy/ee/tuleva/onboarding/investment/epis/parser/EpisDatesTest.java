package ee.tuleva.onboarding.investment.epis.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
  @ValueSource(strings = {"2026-06-11", "teadmata", "Seisuga;;;;"})
  void findsNoDateWhereTheLineHoldsNone(String line) {
    assertThat(EpisDates.findDate(line)).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"31.02.2026", "00.06.2026", "Seisuga: 15.13.2026"})
  void refusesADateThatDoesNotExist(String line) {
    assertThatThrownBy(() -> EpisDates.findDate(line)).isInstanceOf(IllegalArgumentException.class);
  }
}
