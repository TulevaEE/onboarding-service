package ee.tuleva.onboarding.investment.report.publishing.wordpress;

import static java.time.Duration.ofMillis;
import static java.time.Duration.ofSeconds;

import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(WordPressProperties.class)
class WordPressConfiguration {

  @Bean
  WordPressPageReader wordPressPageReader(WordPressProperties properties) {
    return new WordPressPageReader(
        wordPressRestClientBuilder(properties).build(), wordPressRetryTemplate());
  }

  private static RestClient.Builder wordPressRestClientBuilder(WordPressProperties properties) {
    var requestFactory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(ofSeconds(5)).build());
    requestFactory.setReadTimeout(ofSeconds(30));

    var builder = RestClient.builder().requestFactory(requestFactory);
    var apiBase = properties.apiBase();
    if (apiBase != null) {
      builder.baseUrl(apiBase);
    }
    return builder;
  }

  private RetryTemplate wordPressRetryTemplate() {
    var policy =
        RetryPolicy.builder()
            .includes(HttpServerErrorException.class, ResourceAccessException.class)
            .excludes(HttpClientErrorException.class)
            .maxRetries(2)
            .delay(ofMillis(500))
            .multiplier(2)
            .maxDelay(ofSeconds(2))
            .build();
    return new RetryTemplate(policy);
  }
}
