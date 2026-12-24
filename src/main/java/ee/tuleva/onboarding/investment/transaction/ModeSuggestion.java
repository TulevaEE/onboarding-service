package ee.tuleva.onboarding.investment.transaction;

import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record ModeSuggestion(SuggestedMode mode, String reason) {

  static final String PAYLOAD_KEY = "modeSuggestion";

  ModeSuggestion alongside(String finding) {
    return new ModeSuggestion(mode, reason + "; " + finding);
  }

  Map<String, Object> payload() {
    return Map.of("mode", mode.name(), "reason", reason);
  }
}
