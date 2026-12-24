package ee.tuleva.onboarding.user.death;

import java.io.InputStream;
import java.net.URI;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class DeathDataClient {

  private final RestClient restClient;

  DeathDataClient(RestClient.Builder restClientBuilder) {
    this.restClient = restClientBuilder.build();
  }

  InputStream download(URI url) {
    return restClient
        .get()
        .uri(url)
        .exchangeForRequiredValue(
            (request, response) -> {
              if (response.getStatusCode().isError()) {
                var status = response.getStatusCode().value();
                response.close();
                throw new IllegalStateException(
                    "Death data download failed: url=" + url + ", status=" + status);
              }
              return response.getBody();
            },
            false);
  }
}
