package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.risklevel.AmlServiceConfiguration.restClient;
import static java.time.Duration.ofMillis;

import ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison;
import ee.tuleva.onboarding.aml.sanctions.ScreeningThroughAmlService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.RestClient;

@Slf4j
@Configuration
class AmlServiceSanctionCheckServiceConfiguration {

  @Bean
  @Conditional(ScreeningThroughAmlService.class)
  AmlServiceSanctionCheckService amlServiceSanctionCheckService(
      RestClient.Builder builder,
      AmlServiceProperties properties,
      AmlServiceVerdictComparison amlServiceVerdictComparison) {
    log.info("Sanctions and PEP screening goes through aml-service");
    return new AmlServiceSanctionCheckService(
        screeningRestClient(builder, properties),
        screeningRetryTemplate(),
        properties,
        amlServiceVerdictComparison);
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
