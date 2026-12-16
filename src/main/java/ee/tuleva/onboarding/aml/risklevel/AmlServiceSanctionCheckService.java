package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType.COMPANY;
import static ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType.NAME;
import static ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType.PERSON;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdict;
import ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison;
import ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType;
import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.aml.sanctions.ScreenedCompany;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.country.Country;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

@RequiredArgsConstructor
class AmlServiceSanctionCheckService implements PepAndSanctionCheckService {

  private static final String PERSONS = "/v1/screenings/persons";
  private static final String COMPANIES = "/v1/screenings/companies";
  private static final String NAMES = "/v1/screenings/names";

  private final RestClient screeningRestClient;
  private final RetryTemplate screeningRetryTemplate;
  private final AmlServiceProperties properties;
  private final AmlServiceVerdictComparison amlServiceVerdictComparison;

  @Override
  public MatchResponse match(final Person person, final Set<Country> countries) {
    return screen(
        PERSONS,
        PERSON,
        new PersonScreening(
            person.getPersonalCode(), person.getFullName(), countryCodes(countries)));
  }

  @Override
  public MatchResponse matchCompany(final ScreenedCompany company) {
    return screen(COMPANIES, COMPANY, new CompanyScreening(company.registryCode(), company.name()));
  }

  @Override
  public MatchResponse matchName(final String name) {
    return screen(NAMES, NAME, new NameScreening(name));
  }

  private static List<String> countryCodes(Set<Country> countries) {
    return countries.stream()
        .map(Country::getCountryCode)
        .filter(code -> code != null && !code.isBlank())
        .distinct()
        .sorted()
        .toList();
  }

  private MatchResponse screen(String path, SubjectType subjectType, Object screening) {
    String apiToken =
        properties
            .configuredApiToken()
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "aml-service API token is not configured, sending no screening request:"
                            + " path="
                            + path));
    return toMatchResponse(
        path, subjectType, screeningRetryTemplate.invoke(() -> answer(path, screening, apiToken)));
  }

  private @Nullable JsonNode answer(String path, Object screening, String apiToken) {
    return screeningRestClient
        .post()
        .uri(path)
        .contentType(APPLICATION_JSON)
        .accept(APPLICATION_JSON)
        .headers(headers -> headers.setBearerAuth(apiToken))
        .body(screening)
        .retrieve()
        .onStatus(
            status -> !status.is2xxSuccessful(),
            (request, response) -> {
              throw new IllegalStateException(
                  "aml-service did not screen: path="
                      + path
                      + ", status="
                      + response.getStatusCode().value());
            })
        .body(JsonNode.class);
  }

  private MatchResponse toMatchResponse(
      String path, SubjectType subjectType, @Nullable JsonNode answer) {
    JsonNode results = answer == null ? null : answer.get("results");
    JsonNode query = answer == null ? null : answer.get("query");
    if (answer == null
        || !(results instanceof ArrayNode resultArray)
        || query == null
        || !query.isObject()) {
      throw new IllegalStateException(
          "aml-service answered without screening results and query: path=" + path);
    }
    return new MatchResponse(resultArray, query, verdict(subjectType, answer));
  }

  private @Nullable AmlServiceVerdict verdict(SubjectType subjectType, JsonNode answer) {
    JsonNode screeningId = answer.path("screeningId");
    JsonNode sanctionHit = answer.path("sanctionHit");
    JsonNode pepHit = answer.path("pepHit");
    if (screeningId.isMissingNode() && sanctionHit.isMissingNode() && pepHit.isMissingNode()) {
      return null;
    }
    if (screeningId.isIntegralNumber()
        && screeningId.canConvertToLong()
        && sanctionHit.isBoolean()
        && pepHit.isBoolean()) {
      return new AmlServiceVerdict(
          screeningId.longValue(), sanctionHit.booleanValue(), pepHit.booleanValue());
    }
    amlServiceVerdictComparison.countMalformed(subjectType);
    return null;
  }

  static boolean neverReachedAmlService(final Throwable failure) {
    return failure instanceof ResourceAccessException
        && Stream.iterate(failure.getCause(), Objects::nonNull, Throwable::getCause)
            .anyMatch(
                cause ->
                    cause instanceof ConnectException
                        || cause instanceof HttpConnectTimeoutException);
  }

  record PersonScreening(String personalCode, String name, List<String> countries) {}

  record CompanyScreening(String registryCode, String name) {}

  record NameScreening(String name) {}
}
