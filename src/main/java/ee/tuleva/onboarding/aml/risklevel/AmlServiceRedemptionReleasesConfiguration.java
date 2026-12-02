package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.risklevel.AmlServiceConfiguration.amlServiceRestClient;
import static ee.tuleva.onboarding.aml.risklevel.AmlServiceConfiguration.amlServiceRetryTemplate;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.client.RestClient;

@Configuration
class AmlServiceRedemptionReleasesConfiguration {

  @Bean
  @Profile({"!dev & !staging"})
  AmlServiceRedemptionReleases amlServiceRedemptionReleases(
      RestClient.Builder builder, AmlServiceProperties properties) {
    return new AmlServiceRedemptionReleases(
        amlServiceRestClient(builder, properties), amlServiceRetryTemplate(), properties);
  }
}
