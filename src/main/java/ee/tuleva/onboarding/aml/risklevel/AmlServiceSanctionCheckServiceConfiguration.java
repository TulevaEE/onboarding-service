package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.risklevel.AmlServiceConfiguration.restClient;
import static java.time.Duration.ofMillis;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.RestClient;

@Configuration
class AmlServiceSanctionCheckServiceConfiguration {

  @Bean
  @Profile({"!dev & !staging"})
  AmlServiceSanctionCheckService amlServiceSanctionCheckService(
      RestClient.Builder builder, AmlServiceProperties properties) {
    return new AmlServiceSanctionCheckService(
        screeningRestClient(builder, properties), screeningRetryTemplate(), properties);
  }

  static RestClient screeningRestClient(
      RestClient.Builder builder, AmlServiceProperties properties) {
    return restClient(
        builder,
        properties.url(),
        properties.screeningConnectTimeout(),
        properties.screeningReadTimeout());
  }

  static RetryTemplate screeningRetryTemplate() {
    return new RetryTemplate(
        RetryPolicy.builder()
            .predicate(AmlServiceSanctionCheckService::neverReachedAmlService)
            .maxRetries(1)
            .delay(ofMillis(500))
            .build());
  }
}
