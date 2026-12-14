package ee.tuleva.onboarding.notification.email;

import static org.springframework.core.NestedExceptionUtils.getMostSpecificCause;

import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryState;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.web.client.ResourceAccessException;

@Configuration
@Slf4j
class MandrillConfiguration {

  private static final Duration FIRST_RETRY_DELAY = Duration.ofMillis(200);
  private static final Duration PERSON_EMAIL_RETRY_DELAY = Duration.ofSeconds(1);

  @Bean
  @Nullable MandrillClient mandrillClient(
      @Value("${mandrill.url}") String mandrillUrl,
      @Value("${mandrill.key:#{null}}") @Nullable String mandrillKey) {
    if (mandrillKey == null) {
      log.warn("Mandrill key not present, emails will not be sent: mandrillUrl={}", mandrillUrl);
      return null;
    }
    return MandrillClient.using(mandrillKey, URI.create(mandrillUrl));
  }

  @Bean
  static RetryTemplate emailServiceRetryTemplate() {
    return emailServiceRetryTemplateWithFirstDelay(FIRST_RETRY_DELAY);
  }

  static RetryTemplate emailServiceRetryTemplateWithFirstDelay(Duration firstRetryDelay) {
    var policy =
        RetryPolicy.builder()
            .predicate(MandrillConfiguration::mayBeSentAgain)
            .maxRetries(2)
            .delay(firstRetryDelay)
            .multiplier(3)
            .maxDelay(Duration.ofSeconds(2))
            .build();
    return new RetryTemplate(policy);
  }

  @Bean
  static RetryTemplate personEmailRetryTemplate() {
    return personEmailRetryTemplateWithFirstDelay(PERSON_EMAIL_RETRY_DELAY);
  }

  static RetryTemplate personEmailRetryTemplateWithFirstDelay(Duration retryDelay) {
    var policy =
        RetryPolicy.builder()
            .predicate(MandrillHttp::promptlyFailedToReachMandrill)
            .maxRetries(1)
            .delay(retryDelay)
            .build();
    var retryTemplate = new RetryTemplate(policy);
    retryTemplate.setRetryListener(new LogFailureBeforeRetry());
    return retryTemplate;
  }

  private static boolean mayBeSentAgain(Throwable failure) {
    return MandrillHttp.neverReachedMandrill(failure)
        || mandrillAnsweredWithAnError(failure)
        || failedBeforeAnyAnswer(failure);
  }

  private static boolean mandrillAnsweredWithAnError(Throwable failure) {
    return failure instanceof MandrillApiException;
  }

  private static boolean failedBeforeAnyAnswer(Throwable failure) {
    return failure instanceof ResourceAccessException
        && MandrillHttp.causes(failure).noneMatch(HttpTimeoutException.class::isInstance);
  }

  private static class LogFailureBeforeRetry implements RetryListener {
    @Override
    public void beforeRetry(RetryPolicy retryPolicy, Retryable<?> retryable, RetryState state) {
      var cause = getMostSpecificCause(state.getLastException());
      log.warn(
          "Email never reached Mandrill, sending it once more: reason={}, message={}",
          cause.getClass().getSimpleName(),
          cause.getMessage());
    }
  }
}
