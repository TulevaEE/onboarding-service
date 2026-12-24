package ee.tuleva.onboarding.admin;

import static ch.qos.logback.classic.Level.WARN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.server.ResponseStatusException;

class AmlServiceTokenValidatorTest {

  private static final String TOKEN = "aml-service-token";

  private final Logger validatorLogger =
      (Logger) LoggerFactory.getLogger(AmlServiceTokenValidator.class);

  private final ListAppender<ILoggingEvent> validatorLog = new ListAppender<>();

  @BeforeEach
  void captureTheValidatorsLog() {
    validatorLog.start();
    validatorLogger.addAppender(validatorLog);
  }

  @AfterEach
  void releaseTheValidatorsLog() {
    validatorLogger.detachAppender(validatorLog);
  }

  @Test
  void logsARefusedTokenAsAWarning() {
    var validator = new AmlServiceTokenValidator(TOKEN);

    assertThatThrownBy(() -> validator.validate("Bearer other-token"))
        .isInstanceOf(ResponseStatusException.class);

    assertThat(validatorLog.list).extracting(ILoggingEvent::getLevel).containsExactly(WARN);
  }

  @Test
  void keepsTheRefusedTokenOutOfTheLog() {
    var validator = new AmlServiceTokenValidator(TOKEN);

    assertThatThrownBy(() -> validator.validate("Bearer other-token"))
        .isInstanceOf(ResponseStatusException.class);

    assertThat(validatorLog.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .noneMatch(line -> line.contains("other-token"));
  }

  @Test
  void logsNothingOfTheAmlServicesOwnToken() {
    var validator = new AmlServiceTokenValidator(TOKEN);

    validator.validate("Bearer " + TOKEN);

    assertThat(validatorLog.list).isEmpty();
  }

  @Test
  void admitsTheAmlServicesBearerToken() {
    var validator = new AmlServiceTokenValidator(TOKEN);

    assertThatCode(() -> validator.validate("Bearer " + TOKEN)).doesNotThrowAnyException();
  }

  @Test
  void refusesAnotherToken() {
    var validator = new AmlServiceTokenValidator(TOKEN);

    assertThatThrownBy(() -> validator.validate("Bearer other-token"))
        .isInstanceOf(ResponseStatusException.class)
        .extracting(exception -> ((ResponseStatusException) exception).getStatusCode())
        .isEqualTo(UNAUTHORIZED);
  }

  @Test
  void refusesTheTokenWithoutTheBearerScheme() {
    var validator = new AmlServiceTokenValidator(TOKEN);

    assertThatThrownBy(() -> validator.validate(TOKEN))
        .isInstanceOf(ResponseStatusException.class)
        .extracting(exception -> ((ResponseStatusException) exception).getStatusCode())
        .isEqualTo(UNAUTHORIZED);
  }

  @Test
  void refusesEveryCallWhenNoTokenIsConfigured() {
    var validator = new AmlServiceTokenValidator("");

    assertThatThrownBy(() -> validator.validate("Bearer "))
        .isInstanceOf(ResponseStatusException.class)
        .extracting(exception -> ((ResponseStatusException) exception).getStatusCode())
        .isEqualTo(SERVICE_UNAVAILABLE);
  }
}
