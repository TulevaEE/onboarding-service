package ee.tuleva.onboarding.institutionalsector;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class EconomicUnitListClient {

  private final RestClient restClient;
  private final URI listUrl;

  EconomicUnitListClient(
      RestClient.Builder restClientBuilder,
      @Value("${institutional-sector.economic-unit-list-url}") String listUrl) {
    this.restClient = restClientBuilder.build();
    this.listUrl = URI.create(listUrl);
  }

  byte[] download() {
    var workbook = restClient.get().uri(listUrl).retrieve().body(byte[].class);
    if (workbook == null) {
      throw new IllegalStateException("Economic unit list download had no body: url=" + listUrl);
    }
    return workbook;
  }
}
