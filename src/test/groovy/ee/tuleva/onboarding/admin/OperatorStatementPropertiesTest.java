package ee.tuleva.onboarding.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;

class OperatorStatementPropertiesTest {

  @Test
  void withNothingConfiguredABodyMayBeOneMegabyte() {
    var properties = new OperatorStatementProperties(null, null, null, null);

    assertThat(properties.maxBodyBytes()).isEqualTo(1024 * 1024);
  }

  @Test
  void theLargestBodyCapThatCanStillBeReadPastByOneByteIsAccepted() {
    var properties =
        new OperatorStatementProperties(
            Map.of(), null, null, DataSize.ofBytes(Integer.MAX_VALUE - 1L));

    assertThat(properties.maxBodyBytes()).isEqualTo(Integer.MAX_VALUE - 1);
  }

  @ParameterizedTest
  @ValueSource(longs = {Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, 0, -1})
  void aBodyCapTheFilterCannotReadPastByOneByteIsRefusedAtStartup(long bytes) {
    assertThatThrownBy(
            () -> new OperatorStatementProperties(Map.of(), null, null, DataSize.ofBytes(bytes)))
        .isInstanceOf(IllegalStateException.class);
  }
}
