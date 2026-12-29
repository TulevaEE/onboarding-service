package ee.tuleva.onboarding.party.admin;

import static ee.tuleva.onboarding.auth.JwtTokenGenerator.generateJwtToken;
import static ee.tuleva.onboarding.auth.PersonFixture.samplePerson;
import static ee.tuleva.onboarding.auth.authority.Authority.MEMBER;
import static ee.tuleva.onboarding.auth.authority.Authority.SERVICE;
import static ee.tuleva.onboarding.auth.authority.Authority.USER;
import static ee.tuleva.onboarding.auth.jwt.TokenType.ACCESS;
import static ee.tuleva.onboarding.party.admin.AmlServiceEndpointAccessTest.LoginToken.LEFT_UNREAD;
import static ee.tuleva.onboarding.party.admin.AmlServiceEndpointAccessTest.LoginToken.READ;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.AmlServiceTokenValidator;
import ee.tuleva.onboarding.auth.jwt.JwtTokenUtil;
import ee.tuleva.onboarding.auth.partner.PartnerPublicKeyConfiguration;
import ee.tuleva.onboarding.auth.principal.PrincipalService;
import ee.tuleva.onboarding.config.SecurityConfiguration;
import ee.tuleva.onboarding.party.AutomaticGuardianLookups;
import ee.tuleva.onboarding.party.MinorGuardianLookupService;
import ee.tuleva.onboarding.party.RegisterPersonLookupService;
import ee.tuleva.onboarding.populationregister.StoredCitizenshipsReader;
import ee.tuleva.onboarding.populationregister.StoredNamesReader;
import ee.tuleva.onboarding.time.ClockConfig;
import java.net.URI;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@WebMvcTest({RegisterPersonLookupController.class, MinorGuardianLookupController.class})
@Import({
  SecurityConfiguration.class,
  AmlServiceTokenValidator.class,
  JwtTokenUtil.class,
  PartnerPublicKeyConfiguration.class,
  ClockConfig.class
})
@TestPropertySource(properties = "aml-service.api-token=aml-service-token")
class AmlServiceEndpointAccessTest {

  private static final String SERVICE_TOKEN = "aml-service-token";

  private static final List<Class<?>> AML_SERVICE_CONTROLLERS =
      List.of(RegisterPersonLookupController.class, MinorGuardianLookupController.class);

  private static final List<String> ENDPOINTS =
      List.of(
          "/admin/aml-service/person-lookups",
          "/admin/aml-service/person-lookups/with-residence",
          "/admin/aml-service/person-lookups/stored",
          "/admin/aml-service/person-lookups/stored-names",
          "/admin/aml-service/country-codes",
          "/admin/aml-service/minor-guardian-lookups",
          "/admin/aml-service/minor-guardian-lookups/child",
          "/admin/aml-service/minor-guardian-lookups/backfill");

  private static final String A_BODY_EVERY_ENDPOINT_ACCEPTS =
      """
      {"requesterPersonalCode": "38812121215", "personalCode": "60001019906",
       "personalCodes": ["60001019906"], "codes": ["233"], "childPersonalCode": "61506150006", "batchSize": 25}
      """;

  enum Caller {
    WITHOUT_AN_AUTHORIZATION_HEADER(BAD_REQUEST, null),
    WITH_A_USERS_LOGIN_TOKEN(UNAUTHORIZED, "Bearer " + aLoginTokenOf(USER)),
    WITH_A_MEMBERS_LOGIN_TOKEN(UNAUTHORIZED, "Bearer " + aLoginTokenOf(USER, MEMBER)),
    WITH_A_LOGIN_TOKEN_OF_THE_SERVICE_AUTHORITY(UNAUTHORIZED, "Bearer " + aLoginTokenOf(SERVICE)),
    WITH_A_BEARER_THAT_IS_NO_JWT(UNAUTHORIZED, "Bearer someone-else"),
    WITH_THE_BEARER_A_BROWSER_SENDS_WITHOUT_A_TOKEN(UNAUTHORIZED, "Bearer null"),
    WITH_THE_SERVICE_TOKEN_UNDER_ANOTHER_SCHEME(UNAUTHORIZED, "Basic " + SERVICE_TOKEN),
    WITH_THE_SERVICE_TOKEN_AND_NO_SCHEME(UNAUTHORIZED, SERVICE_TOKEN);

    private final HttpStatus refusal;
    private final @Nullable String authorization;

    Caller(HttpStatus refusal, @Nullable String authorization) {
      this.refusal = refusal;
      this.authorization = authorization;
    }

    private static String aLoginTokenOf(String... authorities) {
      return generateJwtToken(samplePerson(), ACCESS, List.of(authorities));
    }
  }

  enum LoginToken {
    READ,
    LEFT_UNREAD
  }

  @Autowired private MockMvc mvc;

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  private RequestMappingHandlerMapping handlerMapping;

  @MockitoBean private PrincipalService principalService;
  @MockitoBean private RegisterPersonLookupService registerPersonLookupService;
  @MockitoBean private StoredCitizenshipsReader storedCitizenshipsReader;
  @MockitoBean private StoredNamesReader storedNamesReader;
  @MockitoBean private MinorGuardianLookupService minorGuardianLookupService;
  @MockitoBean private AutomaticGuardianLookups automaticGuardianLookups;

  @Test
  void theEndpointsCalledHereAreEveryEndpointTheAmlServiceControllersServe() {
    assertThat(
            handlerMapping.getHandlerMethods().entrySet().stream()
                .filter(route -> AML_SERVICE_CONTROLLERS.contains(route.getValue().getBeanType()))
                .flatMap(route -> route.getKey().getPatternValues().stream()))
        .containsExactlyInAnyOrderElementsOf(ENDPOINTS);
  }

  @ParameterizedTest
  @MethodSource("everyEndpoint")
  void admitsTheAmlServicesTokenOnEveryEndpoint(String endpoint) throws Exception {
    call(URI.create(endpoint), "Bearer " + SERVICE_TOKEN).andExpect(status().isOk());
  }

  @ParameterizedTest
  @MethodSource("everyEndpoint")
  void leavesALoginTokenUnreadOnEveryEndpoint(String endpoint) throws Exception {
    call(URI.create(endpoint), Caller.WITH_A_USERS_LOGIN_TOKEN.authorization)
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(principalService);
  }

  @ParameterizedTest
  @MethodSource("everyEndpointByEveryCallerWithoutTheServiceToken")
  void refusesEveryCallerWithoutTheAmlServicesTokenOnEveryEndpoint(String endpoint, Caller caller)
      throws Exception {
    call(URI.create(endpoint), caller.authorization).andExpect(status().is(caller.refusal.value()));

    verifyNoInteractions(
        registerPersonLookupService,
        storedCitizenshipsReader,
        storedNamesReader,
        minorGuardianLookupService,
        automaticGuardianLookups);
  }

  @ParameterizedTest
  @MethodSource("pathsWrittenAnotherWay")
  void aPathWrittenAnotherWayOpensNothingToALoginToken(
      String path, HttpStatus refusal, LoginToken loginToken) throws Exception {
    call(URI.create(path), Caller.WITH_A_USERS_LOGIN_TOKEN.authorization)
        .andExpect(status().is(refusal.value()));

    verifyNoInteractions(
        registerPersonLookupService,
        storedCitizenshipsReader,
        storedNamesReader,
        minorGuardianLookupService,
        automaticGuardianLookups);
    if (loginToken == READ) {
      verify(principalService).getFrom(any(), any(), any());
    } else {
      verifyNoInteractions(principalService);
    }
  }

  private static Stream<String> everyEndpoint() {
    return ENDPOINTS.stream();
  }

  private static Stream<Arguments> everyEndpointByEveryCallerWithoutTheServiceToken() {
    return ENDPOINTS.stream()
        .flatMap(
            endpoint -> Stream.of(Caller.values()).map(caller -> Arguments.of(endpoint, caller)));
  }

  private static Stream<Arguments> pathsWrittenAnotherWay() {
    return Stream.of(
        Arguments.of("/admin/aml-service/person-lookups/", NOT_FOUND, LEFT_UNREAD),
        Arguments.of("/admin/aml-service", NOT_FOUND, LEFT_UNREAD),
        Arguments.of("/admin/%61ml-service/person-lookups", UNAUTHORIZED, LEFT_UNREAD),
        Arguments.of("/admin//aml-service/person-lookups", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/admin/aml-service//person-lookups", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/admin/aml-service;v=1/person-lookups", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/admin/aml-service%2Fperson-lookups", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/admin/aml-service/../../v1/me", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/admin/aml-service/..;/..;/v1/me", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/admin/aml-service/%2e%2e/%2e%2e/v1/me", BAD_REQUEST, LEFT_UNREAD),
        Arguments.of("/ADMIN/AML-SERVICE/person-lookups", NOT_FOUND, READ),
        Arguments.of("/admin/aml-service-2/person-lookups", NOT_FOUND, READ),
        Arguments.of("/v1/me", NOT_FOUND, READ));
  }

  private ResultActions call(URI path, @Nullable String authorization) throws Exception {
    MockHttpServletRequestBuilder request =
        post(path).contentType(APPLICATION_JSON).content(A_BODY_EVERY_ENDPOINT_ACCEPTS);
    return mvc.perform(
        authorization == null ? request : request.header("Authorization", authorization));
  }
}
