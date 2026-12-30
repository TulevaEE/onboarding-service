package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.AmlCheckType.POLITICALLY_EXPOSED_PERSON_AUTO;
import static ee.tuleva.onboarding.aml.AmlCheckType.SANCTION;
import static ee.tuleva.onboarding.aml.risklevel.AmlServiceSanctionCheckServiceConfiguration.screeningRetryTemplate;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.POLITICALLY_EXPOSED;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.SANCTIONED;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ee.tuleva.onboarding.aml.AmlCheck;
import ee.tuleva.onboarding.aml.AmlCheckRepository;
import ee.tuleva.onboarding.aml.AmlService;
import ee.tuleva.onboarding.aml.SanctionAndPepScreener;
import ee.tuleva.onboarding.aml.ScreeningStateComparison;
import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.ScreenedCompany;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import ee.tuleva.onboarding.conversion.UserConversionService;
import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.kyc.KycCountryService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

class AmlServiceSanctionCheckServiceTest {

  private static final String BASE_URL = "https://aml-service.test";
  private static final String PERSONS_URL = BASE_URL + "/v1/screenings/persons";
  private static final String COMPANIES_URL = BASE_URL + "/v1/screenings/companies";
  private static final String NAMES_URL = BASE_URL + "/v1/screenings/names";
  private static final String API_TOKEN = "test-api-token-of-at-least-thirty-two-characters";

  private static final String PERSON_RESULTS =
      """
      [
        {
          "id": "Q123",
          "caption": "Peeter Meeter",
          "schema": "Person",
          "properties": {"topics": ["role.pep"], "country": ["ee"]},
          "match": true,
          "score": 0.97
        }
      ]
      """;

  private static final String PERSON_QUERY =
      """
      {
        "schema": "Person",
        "properties": {
          "name": ["Peeter Meeter"],
          "birthDate": ["1888-08-08"],
          "country": ["ee", "fi"],
          "gender": ["male"]
        }
      }
      """;

  private static final String COMPANY_RESULTS =
      """
      [
        {
          "id": "NK-company",
          "caption": "Test Company OÜ",
          "schema": "Company",
          "properties": {"topics": ["sanction"], "country": ["ee"]},
          "match": true,
          "score": 0.91
        }
      ]
      """;

  private static final String COMPANY_QUERY =
      """
      {
        "schema": "Company",
        "properties": {
          "name": ["Test Company OÜ"],
          "registrationNumber": ["12345678"],
          "country": ["ee"]
        }
      }
      """;

  private static final String NAME_QUERY =
      """
      {"schema": "LegalEntity", "properties": {"name": ["Test Payer"]}}
      """;

  private static final String PERSON_ANSWER =
      """
      {"results": %s, "query": %s, "screeningId": 123, "sanctionHit": false, "pepHit": true}
      """
          .formatted(PERSON_RESULTS, PERSON_QUERY);
  private static final String COMPANY_ANSWER =
      """
      {"results": %s, "query": %s, "screeningId": 124, "sanctionHit": true, "pepHit": false}
      """
          .formatted(COMPANY_RESULTS, COMPANY_QUERY);
  private static final String NAME_ANSWER =
      """
      {"results": [], "query": %s, "sanctionHit": false, "pepHit": false}
      """
          .formatted(NAME_QUERY);

  private static final ScreenedCompany COMPANY = new ScreenedCompany("Test Company OÜ", "12345678");

  private final JsonMapper jsonMapper = JsonMapper.builder().build();
  private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

  private final PersonImpl person = new PersonImpl("38888888888", "Peeter", "Meeter");

  private final RestClient.Builder restClientBuilder = RestClient.builder().baseUrl(BASE_URL);
  private final MockRestServiceServer server =
      MockRestServiceServer.bindTo(restClientBuilder).build();
  private final RestClient screeningRestClient = restClientBuilder.build();

  @Test
  void screensAPersonByCodeFullNameAndTheCountryCodesGivenWithTheBearerToken() {
    server
        .expect(once(), requestTo(PERSONS_URL))
        .andExpect(method(POST))
        .andExpect(header(AUTHORIZATION, "Bearer " + API_TOKEN))
        .andExpect(
            content()
                .json(
                    """
                    {
                      "personalCode": "38888888888",
                      "name": "Peeter Meeter",
                      "countries": ["FI", "lv"]
                    }
                    """,
                    true))
        .andRespond(withSuccess(PERSON_ANSWER, APPLICATION_JSON));

    service(API_TOKEN)
        .match(
            person,
            Set.of(new Country("FI"), new Country("lv"), new Country(" "), new Country(null)));

    server.verify();
  }

  @Test
  void screensACompanyByRegistryCodeAndNameWithTheBearerToken() {
    server
        .expect(once(), requestTo(COMPANIES_URL))
        .andExpect(method(POST))
        .andExpect(header(AUTHORIZATION, "Bearer " + API_TOKEN))
        .andExpect(
            content().json("{\"registryCode\": \"12345678\", \"name\": \"Test Company OÜ\"}", true))
        .andRespond(withSuccess(COMPANY_ANSWER, APPLICATION_JSON));

    service(API_TOKEN).matchCompany(COMPANY);

    server.verify();
  }

  @Test
  void screensANameWithTheBearerToken() {
    server
        .expect(once(), requestTo(NAMES_URL))
        .andExpect(method(POST))
        .andExpect(header(AUTHORIZATION, "Bearer " + API_TOKEN))
        .andExpect(content().json("{\"name\": \"Test Payer\"}", true))
        .andRespond(withSuccess(NAME_ANSWER, APPLICATION_JSON));

    service(API_TOKEN).matchName("Test Payer");

    server.verify();
  }

  @Test
  void givesThePersonsResultsQueryAndHitsAsAmlServiceAnsweredThem() {
    server.expect(requestTo(PERSONS_URL)).andRespond(withSuccess(PERSON_ANSWER, APPLICATION_JSON));

    MatchResponse response = service(API_TOKEN).match(person, Set.of());

    assertThat(response)
        .isEqualTo(
            new MatchResponse(
                results(PERSON_RESULTS),
                jsonMapper.readTree(PERSON_QUERY),
                Set.of(POLITICALLY_EXPOSED)));
  }

  @Test
  void givesTheCompanysResultsQueryAndHitsAsAmlServiceAnsweredThem() {
    server
        .expect(requestTo(COMPANIES_URL))
        .andRespond(withSuccess(COMPANY_ANSWER, APPLICATION_JSON));

    MatchResponse response = service(API_TOKEN).matchCompany(COMPANY);

    assertThat(response)
        .isEqualTo(
            new MatchResponse(
                results(COMPANY_RESULTS), jsonMapper.readTree(COMPANY_QUERY), Set.of(SANCTIONED)));
  }

  @Test
  void givesANamesEmptyResultsQueryAndHitsAsAmlServiceAnsweredThem() {
    server.expect(requestTo(NAMES_URL)).andRespond(withSuccess(NAME_ANSWER, APPLICATION_JSON));

    MatchResponse response = service(API_TOKEN).matchName("Test Payer");

    assertThat(response).isEqualTo(clearNameResponse());
  }

  @Test
  void theScreenerRecordsTheHitsAmlServiceAnswered() {
    server
        .expect(requestTo(PERSONS_URL))
        .andRespond(
            withSuccess(
                """
                {"results": %s, "query": %s, "screeningId": 42, "sanctionHit": true, "pepHit": false}
                """
                    .formatted(PERSON_RESULTS, PERSON_QUERY),
                APPLICATION_JSON));

    List<AmlCheck> checks = screener().addSanctionAndPepCheckIfMissing(person, Set.of());

    assertThat(checks)
        .extracting(AmlCheck::getType, AmlCheck::isSuccess)
        .containsExactly(tuple(POLITICALLY_EXPOSED_PERSON_AUTO, true), tuple(SANCTION, false));
  }

  @Test
  void theScreenerRecordsNoCheckAndCountsAFailedScreeningOnAnAnswerWithoutHits() {
    server
        .expect(requestTo(PERSONS_URL))
        .andRespond(
            withSuccess(
                "{\"results\": %s, \"query\": %s, \"screeningId\": 42}"
                    .formatted(PERSON_RESULTS, PERSON_QUERY),
                APPLICATION_JSON));

    List<AmlCheck> checks = screener().addSanctionAndPepCheckIfMissing(person, Set.of());

    assertThat(checks).isEmpty();
    assertThat(meterRegistry.get("aml.screening.failure").tag("phase", "match").counter().count())
        .isEqualTo(1.0);
  }

  private SanctionAndPepScreener screener() {
    AmlCheckRepository amlCheckRepository = mock(AmlCheckRepository.class);
    given(amlCheckRepository.save(any(AmlCheck.class)))
        .willAnswer(invocation -> invocation.getArgument(0));
    return new SanctionAndPepScreener(
        amlCheckRepository,
        service(API_TOKEN),
        mock(KycCountryService.class),
        jsonMapper,
        meterRegistry,
        new AmlService(
            amlCheckRepository,
            mock(ApplicationEventPublisher.class),
            mock(UserConversionService.class),
            mock(ScreeningStateComparison.class)));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"sanctionHit\": \"false\", \"pepHit\": true",
        "\"sanctionHit\": false, \"pepHit\": 1",
        "\"sanctionHit\": null, \"pepHit\": false",
        "\"sanctionHit\": false",
        "\"pepHit\": true",
        "\"other\": true"
      })
  void failsWithoutAskingAgainOnAnAnswerWithoutBothHitsAsBooleans(String hits) {
    server
        .expect(once(), requestTo(NAMES_URL))
        .andRespond(
            withSuccess(
                "{\"results\": [], \"query\": %s, \"screeningId\": 123, %s}"
                    .formatted(NAME_QUERY, hits),
                APPLICATION_JSON));

    assertThatThrownBy(() -> service(API_TOKEN).matchName("Test Payer"))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @Test
  void failsOnABlankNameWhichAmlServiceRefusesToScreen() {
    server
        .expect(once(), requestTo(NAMES_URL))
        .andExpect(content().json("{\"name\": \" \"}", true))
        .andRespond(withStatus(BAD_REQUEST));

    assertThatThrownBy(() -> service(API_TOKEN).matchName(" "))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @ParameterizedTest
  @ValueSource(ints = {302, 400, 401, 404, 500, 502, 503, 504})
  void failsWithoutAskingAgainOnAnAnswerThatIsNotASuccess(int status) {
    server
        .expect(once(), requestTo(PERSONS_URL))
        .andRespond(
            withStatus(HttpStatus.valueOf(status))
                .contentType(APPLICATION_JSON)
                .body(PERSON_ANSWER));

    assertThatThrownBy(() -> service(API_TOKEN).match(person, Set.of()))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @Test
  void failsAfterAskingTwiceWhenTheConnectionIsRefused() {
    server
        .expect(times(2), requestTo(NAMES_URL))
        .andRespond(withException(new ConnectException("Connection refused")));

    assertThatThrownBy(() -> service(API_TOKEN).matchName("Test Payer"))
        .isInstanceOf(ResourceAccessException.class);
    server.verify();
  }

  @Test
  void asksOnceMoreWhenConnectingTimesOut() {
    server
        .expect(requestTo(NAMES_URL))
        .andRespond(withException(new HttpConnectTimeoutException("connect timed out")));
    server.expect(requestTo(NAMES_URL)).andRespond(withSuccess(NAME_ANSWER, APPLICATION_JSON));

    assertThat(service(API_TOKEN).matchName("Test Payer")).isEqualTo(clearNameResponse());
    server.verify();
  }

  @Test
  void failsWithoutAskingAgainWhenTheAnswerTimesOut() {
    server
        .expect(once(), requestTo(PERSONS_URL))
        .andRespond(withException(new HttpTimeoutException("request timed out")));

    assertThatThrownBy(() -> service(API_TOKEN).match(person, Set.of()))
        .isInstanceOf(ResourceAccessException.class);
    server.verify();
  }

  @Test
  void failsWithoutAskingAgainOnAnotherIoError() {
    server
        .expect(once(), requestTo(PERSONS_URL))
        .andRespond(withException(new IOException("connection reset")));

    assertThatThrownBy(() -> service(API_TOKEN).match(person, Set.of()))
        .isInstanceOf(ResourceAccessException.class);
    server.verify();
  }

  @Test
  void failsWithoutAskingAgainOnABadGateway() {
    server.expect(once(), requestTo(PERSONS_URL)).andRespond(withStatus(BAD_GATEWAY));

    assertThatThrownBy(() -> service(API_TOKEN).match(person, Set.of()))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "[]"})
  void failsOnAnEmptyAnswer(String body) {
    server.expect(once(), requestTo(NAMES_URL)).andRespond(withSuccess(body, APPLICATION_JSON));

    assertThatThrownBy(() -> service(API_TOKEN).matchName("Test Payer"))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"query\": {}",
        "\"results\": []",
        "\"results\": null, \"query\": {}",
        "\"results\": [], \"query\": null",
        "\"results\": {}, \"query\": {}",
        "\"results\": [], \"query\": []",
        "\"results\": [], \"query\": \"Test Payer\""
      })
  void failsOnAnAnswerWithoutAResultsArrayAndAQueryObject(String resultsAndQuery) {
    server
        .expect(once(), requestTo(NAMES_URL))
        .andRespond(
            withSuccess(
                "{%s, \"screeningId\": 123, \"sanctionHit\": false, \"pepHit\": false}"
                    .formatted(resultsAndQuery),
                APPLICATION_JSON));

    assertThatThrownBy(() -> service(API_TOKEN).matchName("Test Payer"))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @Test
  void failsOnASuccessWithoutAnAnswer() {
    server.expect(once(), requestTo(NAMES_URL)).andRespond(withSuccess());

    assertThatThrownBy(() -> service(API_TOKEN).matchName("Test Payer"))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  @Test
  void failsOnAnAnswerThatIsNotJson() {
    server
        .expect(once(), requestTo(NAMES_URL))
        .andRespond(withSuccess("{\"results\": [", APPLICATION_JSON));

    assertThatThrownBy(() -> service(API_TOKEN).matchName("Test Payer"))
        .isInstanceOf(RestClientException.class);
    server.verify();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   "})
  void sendsNoRequestWithoutAnApiToken(@Nullable String apiToken) {
    assertThatThrownBy(() -> service(apiToken).match(person, Set.of()))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> service(apiToken).matchCompany(COMPANY))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> service(apiToken).matchName("Test Payer"))
        .isInstanceOf(IllegalStateException.class);
    server.verify();
  }

  private ArrayNode results(String json) {
    return (ArrayNode) jsonMapper.readTree(json);
  }

  private MatchResponse clearNameResponse() {
    return new MatchResponse(results("[]"), jsonMapper.readTree(NAME_QUERY), Set.of());
  }

  private AmlServiceSanctionCheckService service(@Nullable String apiToken) {
    return new AmlServiceSanctionCheckService(
        screeningRestClient,
        screeningRetryTemplate(),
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
