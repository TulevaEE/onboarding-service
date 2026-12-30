package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.risklevel.AmlServiceConfiguration.restClient;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.client.RestClient;

@Configuration
class AmlServiceScreeningStateComparisonConfiguration {

  @Bean
  @Profile({"!dev & !staging"})
  AmlServiceScreeningStateComparison amlServiceScreeningStateComparison(
      RestClient.Builder builder, AmlServiceProperties properties, Clock clock) {
    return new AmlServiceScreeningStateComparison(
        screeningStateRestClient(builder, properties), properties, clock);
  }

  static RestClient screeningStateRestClient(
      RestClient.Builder builder, AmlServiceProperties properties) {
    return restClient(
        builder,
        properties.url(),
        properties.screeningStateConnectTimeout(),
        properties.screeningStateReadTimeout());
  }
}
