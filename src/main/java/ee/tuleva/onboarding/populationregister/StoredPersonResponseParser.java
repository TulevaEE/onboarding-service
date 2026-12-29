package ee.tuleva.onboarding.populationregister;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
class StoredPersonResponseParser {

  private final JsonMapper jsonMapper;

  Optional<PersonResponse> personIn(PopulationRegisterResponse stored) {
    List<Map<String, Object>> response = stored.getResponse();
    if (response == null || response.isEmpty()) {
      return Optional.empty();
    }
    try {
      return Optional.ofNullable(
          jsonMapper.convertValue(response.getFirst(), PersonResponse.class));
    } catch (JacksonException | IllegalArgumentException e) {
      log.warn(
          "Skipping unusable stored population register response: messageId={}, error={}",
          stored.getMessageId(),
          e.getClass().getSimpleName());
      return Optional.empty();
    }
  }
}
