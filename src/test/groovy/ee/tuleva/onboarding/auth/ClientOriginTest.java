package ee.tuleva.onboarding.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClientOriginTest {

  @Test
  void knownCountry_isTheCountryCloudflarePlacedTheVisitorIn() {
    var origin = new ClientOrigin("203.0.113.7", "FI", "Mozilla/5.0");

    assertThat(origin.knownCountry()).contains("FI");
  }

  @Test
  void knownCountry_isEmptyWhenNoCountryCameWithTheRequest() {
    var origin = new ClientOrigin("203.0.113.7", null, "Mozilla/5.0");

    assertThat(origin.knownCountry()).isEmpty();
  }

  @Test
  void knownCountry_isEmptyWhenCloudflareCouldNotPlaceTheVisitor() {
    var origin = new ClientOrigin("203.0.113.7", "XX", "Mozilla/5.0");

    assertThat(origin.knownCountry()).isEmpty();
  }

  @Test
  void knownCountry_isEmptyWhenTheVisitorCameThroughTor() {
    var origin = new ClientOrigin("203.0.113.7", "T1", "Mozilla/5.0");

    assertThat(origin.knownCountry()).isEmpty();
  }

  @Test
  void knownCountry_isEmptyWhenTheCountryIsBlank() {
    var origin = new ClientOrigin("203.0.113.7", " ", "Mozilla/5.0");

    assertThat(origin.knownCountry()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"xx", "t1"})
  void knownCountry_isEmptyForCloudflaresCodesPlacingNoCountryWhateverTheirCase(String code) {
    var origin = new ClientOrigin("203.0.113.7", code, "Mozilla/5.0");

    assertThat(origin.knownCountry()).isEmpty();
  }

  @Test
  void knownCountry_isInUpperCase() {
    var origin = new ClientOrigin("203.0.113.7", "fi", "Mozilla/5.0");

    assertThat(origin.knownCountry()).contains("FI");
  }
}
