package ee.tuleva.onboarding.user.death;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.restclient.test.autoconfigure.RestClientTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

@RestClientTest(DeathDataClient.class)
class DeathDataClientTest {

  private static final URI CURRENT_YEAR =
      URI.create("https://opendata.smit.ee/etl/rahvastik/surmaandmed_jooksev_aasta.csv");

  @Autowired DeathDataClient client;

  @Autowired MockRestServiceServer server;

  @Test
  void downloadsTheFileFromTheGivenAddress() throws IOException {
    var csv = "eesnimi;perenimi;isikukood;synni_kp;surma_kp\r\n".getBytes(UTF_8);
    server
        .expect(requestTo(CURRENT_YEAR))
        .andExpect(method(GET))
        .andRespond(withSuccess(csv, MediaType.APPLICATION_OCTET_STREAM));

    try (var download = client.download(CURRENT_YEAR)) {
      assertThat(download).hasBinaryContent(csv);
    }
  }

  @Test
  void aFileNoLongerAtItsAddressFailsTheDownload() {
    server.expect(requestTo(CURRENT_YEAR)).andRespond(withResourceNotFound());

    assertThatThrownBy(() -> client.download(CURRENT_YEAR))
        .isInstanceOf(IllegalStateException.class);
  }
}
