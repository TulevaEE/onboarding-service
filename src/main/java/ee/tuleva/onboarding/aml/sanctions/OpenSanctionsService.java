package ee.tuleva.onboarding.aml.sanctions;

import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.personalcode.PersonalCode;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

@Slf4j
@Service
@Profile("!dev")
@Conditional(ScreeningAgainstYente.class)
class OpenSanctionsService implements PepAndSanctionCheckService {

  private static final String ESTONIA = "ee";
  private static final String NAME_QUERY_KEY = "payer";

  private final RestTemplate restTemplate;
  private final JsonMapper objectMapper;
  private final String baseUrl;
  private final RetryTemplate retryTemplate;

  public OpenSanctionsService(
      RestTemplateBuilder restTemplateBuilder,
      JsonMapper objectMapper,
      @Value("${opensanctions.url}") String baseUrl,
      @Value("${opensanctions.connect-timeout:5s}") Duration connectTimeout,
      @Value("${opensanctions.read-timeout:30s}") Duration readTimeout,
      @Value("${opensanctions.retry-delay:500ms}") Duration retryDelay) {
    this.restTemplate =
        restTemplateBuilder.connectTimeout(connectTimeout).readTimeout(readTimeout).build();
    this.objectMapper = objectMapper;
    this.baseUrl = baseUrl;
    this.retryTemplate = new RetryTemplate(retryPolicy(retryDelay));
    log.info("Sanctions and PEP screening goes to yente directly");
  }

  private static RetryPolicy retryPolicy(Duration retryDelay) {
    return RetryPolicy.builder()
        .includes(HttpServerErrorException.class, ResourceAccessException.class)
        .excludes(HttpClientErrorException.class)
        .maxRetries(2)
        .delay(retryDelay)
        .build();
  }

  @Override
  @SneakyThrows
  public MatchResponse match(Person person, Set<Country> countries) {
    var personalCode = person.getPersonalCode();
    var fullName = person.getFullName();
    var countryCodes = getCountryCodes(countries);
    var gender = PersonalCode.getGender(personalCode).name().toLowerCase();
    var birthDate = PersonalCode.getDateOfBirth(personalCode).toString();
    var properties =
        new PersonProperties(List.of(fullName), List.of(birthDate), countryCodes, List.of(gender));
    var personQuery = new PersonQuery(properties);

    return executeMatch(personalCode, personQuery);
  }

  @Override
  @SneakyThrows
  public MatchResponse matchCompany(ScreenedCompany company) {
    var registryCode = company.registryCode();
    var properties =
        new CompanyProperties(List.of(company.name()), List.of(registryCode), Set.of(ESTONIA));
    var companyQuery = new CompanyQuery(properties);

    return executeMatch(registryCode, companyQuery);
  }

  @Override
  public MatchResponse matchName(String name) {
    return executeMatch(NAME_QUERY_KEY, new LegalEntityQuery(new NameProperties(List.of(name))));
  }

  @SneakyThrows
  private MatchResponse executeMatch(String queryKey, Object query) {
    var matchRequest = Map.of("queries", Map.of(queryKey, query));

    String json =
        retryTemplate.invoke(
            () ->
                restTemplate.postForObject(
                    baseUrl + MATCH_URL, new HttpEntity<>(matchRequest, headers()), String.class));

    JsonNode rootNode = objectMapper.readTree(json);
    JsonNode response = rootNode.path("responses").path(queryKey);
    return new MatchResponse((ArrayNode) response.path("results"), response.path("query"));
  }

  private static final String MATCH_URL =
      "/match/default?algorithm=logic-v1&threshold=0.8&cutoff=0.7"
          + "&topics=role.pep&topics=role.rca&topics=sanction"
          + "&facets=countries&facets=topics&facets=datasets&facets=gender";

  private Set<String> getCountryCodes(Set<Country> countries) {
    var codes = new TreeSet<String>();
    codes.add(ESTONIA);
    countries.stream()
        .map(Country::getCountryCode)
        .filter(code -> code != null && !code.isBlank())
        .map(code -> code.toLowerCase(Locale.ROOT))
        .forEach(codes::add);
    return codes;
  }

  private record PersonProperties(
      List<String> name, List<String> birthDate, Set<String> country, List<String> gender) {}

  private record PersonQuery(String schema, PersonProperties properties) {

    public PersonQuery(PersonProperties properties) {
      this("Person", properties);
    }
  }

  private record CompanyProperties(
      List<String> name, List<String> registrationNumber, Set<String> country) {}

  private record CompanyQuery(String schema, CompanyProperties properties) {

    public CompanyQuery(CompanyProperties properties) {
      this("Company", properties);
    }
  }

  private record NameProperties(List<String> name) {}

  private record LegalEntityQuery(String schema, NameProperties properties) {

    public LegalEntityQuery(NameProperties properties) {
      this("LegalEntity", properties);
    }
  }

  private static HttpHeaders headers() {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setAccept(List.of(MediaType.APPLICATION_JSON));
    return headers;
  }
}
