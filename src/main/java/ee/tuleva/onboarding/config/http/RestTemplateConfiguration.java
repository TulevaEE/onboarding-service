package ee.tuleva.onboarding.config.http;

import static java.nio.charset.StandardCharsets.UTF_8;

import ee.tuleva.onboarding.error.RestResponseErrorHandler;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.restclient.RestTemplateCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestTemplate;

@Configuration
@Slf4j
public class RestTemplateConfiguration {

  @Bean
  @Primary
  RestTemplate restTemplate(
      RestTemplateBuilder restTemplateBuilder, RestResponseErrorHandler errorHandler) {
    return restTemplateBuilder
        .errorHandler(errorHandler)
        .connectTimeout(Duration.ofSeconds(60))
        .readTimeout(Duration.ofSeconds(60))
        .build();
  }

  @Bean
  RestTemplateCustomizer loggingRestTemplateCustomizer() {
    return restTemplate -> {
      List<ClientHttpRequestInterceptor> interceptors =
          new ArrayList<>(restTemplate.getInterceptors());
      restTemplate.setInterceptors(List.of());
      restTemplate.setRequestFactory(
          new BufferingClientHttpRequestFactory(restTemplate.getRequestFactory()));
      interceptors.add(RestTemplateConfiguration::logExchange);
      restTemplate.setInterceptors(interceptors);
    };
  }

  private static ClientHttpResponse logExchange(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    log.info("Sending {} request to {}", request.getMethod(), request.getURI());
    ClientHttpResponse response = execution.execute(request, body);
    log.info("Response status {}", response.getStatusCode());
    log.debug("Response body \n {}", IOUtils.toString(response.getBody(), UTF_8));
    return response;
  }
}
