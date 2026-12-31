package ee.tuleva.onboarding.institutionalsector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;

@RestClientTest(EconomicUnitListClient.class)
@TestPropertySource(
    properties =
        "institutional-sector.economic-unit-list-url="
            + "https://www.stat.ee/sites/default/files/2026-12/%C3%9Cksuste%20nimekiri%201.12.2026.xlsx")
class EconomicUnitListClientTest {

  private static final URI PERCENT_ENCODED_LIST_URL =
      URI.create(
          "https://www.stat.ee/sites/default/files/2026-12/%C3%9Cksuste%20nimekiri%201.12.2026.xlsx");

  @Autowired EconomicUnitListClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void downloadsTheListFromTheConfiguredAddressWithoutEncodingItAgain() {
    var workbook = new byte[] {0x50, 0x4b, 0x03, 0x04};
    server
        .expect(requestTo(PERCENT_ENCODED_LIST_URL))
        .andExpect(method(GET))
        .andRespond(withSuccess(workbook, MediaType.APPLICATION_OCTET_STREAM));

    assertThat(client.download()).isEqualTo(workbook);
  }

  @Test
  void aListNoLongerAtTheConfiguredAddressFailsTheDownload() {
    server.expect(requestTo(PERCENT_ENCODED_LIST_URL)).andRespond(withResourceNotFound());

    assertThatThrownBy(client::download).isInstanceOf(HttpClientErrorException.NotFound.class);
  }
}
