package ee.tuleva.onboarding.testsupport;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.testsupport.DatabaseLeftoverListener.Finding;
import java.util.List;
import org.junit.jupiter.api.Test;

class DatabaseLeftoverListenerTest {

  @Test
  void aClassThatLeavesTheDatabaseAsItWasPasses() {
    var finding = new Finding("PaymentTest", List.of());

    assertThatCode(finding::failOnLeftovers).doesNotThrowAnyException();
  }

  @Test
  void aClassThatChangesTheDatabaseFails() {
    var finding =
        new Finding(
            "PaymentTest",
            List.of(new TableChange("public.payment", List.of(List.of("2", "SENT")), List.of())));

    assertThatThrownBy(finding::failOnLeftovers).isInstanceOf(AssertionError.class);
  }
}
