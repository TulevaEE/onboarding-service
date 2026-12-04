package ee.tuleva.onboarding.investment.event.trigger;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record JobRerunRequest(
    @NotNull @Size(max = LONGEST_REASON) @Pattern(regexp = AT_LEAST_THREE_NON_BLANK_CHARACTERS)
        String reason) {

  static final int LONGEST_REASON = 1000;
  static final String AT_LEAST_THREE_NON_BLANK_CHARACTERS = "(?s)(\\s*\\S){3}.*";
}
