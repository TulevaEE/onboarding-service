package ee.tuleva.onboarding.aml.risklevel;

import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

class AmlServiceRedemptionReleasesTest {

  private static final String BASE_URL = "https://aml-service.test";
  private static final String RELEASES_URL = BASE_URL + "/v1/redemption-releases";
  private static final String API_TOKEN = "test-api-token-of-at-least-thirty-two-characters";
  private static final UUID HELD = UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5");
  private static final UUID HELD_BEFORE_HOLD_TIMES =
      UUID.fromString("6f1c2a5e-8f3b-4d47-9a51-0c5e2b7d9e14");
  private static final String USABLE =
      """
      {"releaseId": 8, "id": "6f1c2a5e-8f3b-4d47-9a51-0c5e2b7d9e14", "heldAt": null,
       "reasons": ["MANUAL"], "by": "specialist@example.com", "reason": "Manual hold cleared"}
      """;

  private final RestClient.Builder restClientBuilder = RestClient.builder().baseUrl(BASE_URL);
  private final MockRestServiceServer server =
      MockRestServiceServer.bindTo(restClientBuilder).build();
  private final RestClient restClient = restClientBuilder.build();

  @Test
  void asksForThePendingReleasesWithTheBearerToken() {
    server
        .expect(once(), requestTo(RELEASES_URL))
        .andExpect(method(GET))
        .andExpect(header(AUTHORIZATION, "Bearer " + API_TOKEN))
        .andRespond(
            withSuccess(
                """
                [{"releaseId": 7, "id": "2db696b5-00ee-4937-87b4-8192c675e4b5",
                  "heldAt": "2026-12-01T09:00:00.123456Z", "reasons": ["HIGH_RISK", "PEP"],
                  "by": " Specialist@Example.com", "reason": "Contact person agreed. "},
                """
                    + USABLE
                    + "]",
                APPLICATION_JSON));

    assertThat(releases(API_TOKEN).pending())
        .containsExactly(
            new RedemptionRelease(
                7L,
                HELD,
                Instant.parse("2026-12-01T09:00:00.123456Z"),
                Set.of("HIGH_RISK", "PEP"),
                " Specialist@Example.com",
                "Contact person agreed. "),
            new RedemptionRelease(
                8L,
                HELD_BEFORE_HOLD_TIMES,
                null,
                Set.of("MANUAL"),
                "specialist@example.com",
                "Manual hold cleared"));
    server.verify();
  }

  @Test
  void asksOnceMoreAfterAServerErrorAndThenRefuses() {
    server.expect(times(2), requestTo(RELEASES_URL)).andRespond(withServerError());

    assertThatThrownBy(() -> releases(API_TOKEN).pending())
        .isInstanceOf(HttpServerErrorException.class);
    server.verify();
  }

  @Test
  void refusesAnAnswerWithoutAList() {
    server
        .expect(once(), requestTo(RELEASES_URL))
        .andRespond(withSuccess("null", APPLICATION_JSON));

    assertThatThrownBy(() -> releases(API_TOKEN).pending())
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "null",
        "{\"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null, \"reasons\":"
            + " [\"PEP\"], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"heldAt\": null, \"reasons\": [\"PEP\"], \"by\": \"b\","
            + " \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"reasons\":"
            + " [\"PEP\"], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [\"PEP\", null], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [\"PEP\"], \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [\"PEP\"], \"by\": \"b\"}",
        "{\"releaseId\": \"seven\", \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\","
            + " \"heldAt\": null, \"reasons\": [\"PEP\"], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"not-a-uuid\", \"heldAt\": null, \"reasons\": [\"PEP\"],"
            + " \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\":"
            + " \"yesterday\", \"reasons\": [\"PEP\"], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [\"PEP\", \" \"], \"by\": \"b\", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [\"PEP\"], \"by\": \" \", \"reason\": \"r\"}",
        "{\"releaseId\": 7, \"id\": \"2db696b5-00ee-4937-87b4-8192c675e4b5\", \"heldAt\": null,"
            + " \"reasons\": [\"PEP\"], \"by\": \"b\", \"reason\": \"\"}"
      })
  void leavesOutAnUnusableReleaseAndKeepsTheOthers(String unusable) {
    server
        .expect(once(), requestTo(RELEASES_URL))
        .andRespond(withSuccess("[" + unusable + ", " + USABLE + "]", APPLICATION_JSON));

    assertThat(releases(API_TOKEN).pending())
        .containsExactly(
            new RedemptionRelease(
                8L,
                HELD_BEFORE_HOLD_TIMES,
                null,
                Set.of("MANUAL"),
                "specialist@example.com",
                "Manual hold cleared"));
    server.verify();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   "})
  void sendsNoRequestWithoutAnApiToken(@Nullable String apiToken) {
    assertThatThrownBy(() -> releases(apiToken).pending())
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  private AmlServiceRedemptionReleases releases(@Nullable String apiToken) {
    return new AmlServiceRedemptionReleases(
        restClient,
        AmlServiceConfiguration.amlServiceRetryTemplate(),
        new AmlServiceProperties(
            BASE_URL,
            apiToken,
            ofSeconds(5),
            ofSeconds(60),
            ofSeconds(1),
            ofSeconds(2),
            ofSeconds(1),
            ofSeconds(3),
            ofSeconds(5),
            ofSeconds(118),
            ofSeconds(1),
            ofSeconds(2)));
  }
}
