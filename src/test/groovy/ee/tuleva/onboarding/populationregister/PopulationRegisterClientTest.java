package ee.tuleva.onboarding.populationregister;

import static ch.qos.logback.classic.Level.WARN;
import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PERSONAL_CUSTODY;
import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PROPERTY_CUSTODY;
import static ee.tuleva.onboarding.populationregister.CustodyValidity.VALID;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterPerson.Status.ALIVE;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.CUSTODY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY_WITH_EMAIL;
import static java.time.Duration.ZERO;
import static java.time.Duration.ofMinutes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.time.TestClockHolder;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@SpringJUnitConfig(classes = PopulationRegisterClientTest.TestConfig.class)
class PopulationRegisterClientTest {

  private static final String BASE_URL = "http://population-register.local/v1";
  private static final String ISIKUD_URL = BASE_URL + "/isikud";
  private static final String CLIENT_ID = "EE/COM/14118923/tuleva-fund-management";
  private static final String PERSONAL_CODE = "48503150000";
  private static final String REQUESTER = "38812121215";
  private static final Duration MAX_AGE = ofMinutes(15);

  @Autowired RestPopulationRegisterClient client;
  @Autowired MockRestServiceServer server;
  @Autowired PopulationRegisterResponseStore store;

  @BeforeEach
  void resetMocks() {
    server.reset();
    reset(store);
    given(store.findFresh(any(), any(), any())).willReturn(Optional.empty());
  }

  @Test
  void fetchPersonMapsIdentityAndSendsMinimisedRequest() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("X-Road-Client", CLIENT_ID))
        .andExpect(header("RR-Request-Reason", "oigustatud"))
        .andExpect(jsonPath("$.isikukoodid[0]").value(PERSONAL_CODE))
        .andExpect(jsonPath("$.andmevaljad.isikuandmed").isNotEmpty())
        .andExpect(jsonPath("$.andmevaljad.suhted").isEmpty())
        .andExpect(jsonPath("$.andmevaljad.hooldusoigused").isEmpty())
        .andExpect(jsonPath("$.andmevaljad.dokumendid").isEmpty())
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person)
        .isEqualTo(
            new PopulationRegisterPerson(
                PERSONAL_CODE,
                "Mari",
                "Maasikas",
                LocalDate.of(1985, 3, 15),
                ALIVE,
                "EE",
                List.of("EE")));
    assertThat(person.isAlive()).isTrue();
    server.verify();
  }

  @Test
  void identifiesTheRequesterNotTheLookedUpPersonToTheRegister() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(header("X-Road-UserId", REQUESTER))
        .andExpect(jsonPath("$.isikukoodid[0]").value(PERSONAL_CODE))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE);

    server.verify();
  }

  @Test
  void fetchCustodyRightsMapsPropertyCustodyAndRequestsCustodyGroup() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("X-Road-UserId", PERSONAL_CODE))
        .andExpect(jsonPath("$.andmevaljad.hooldusoigused").isNotEmpty())
        .andExpect(jsonPath("$.andmevaljad.dokumendid").isEmpty())
        .andRespond(withSuccess(custodyResponse(), APPLICATION_JSON));

    List<CustodyRight> rights = client.fetchCustodyRights(PERSONAL_CODE, MAX_AGE).data();

    assertThat(rights)
        .containsExactly(
            new CustodyRight("61509070000", PERSONAL_CUSTODY, VALID, ALIVE),
            new CustodyRight("61509070000", PROPERTY_CUSTODY, VALID, ALIVE));
    assertThat(rights)
        .filteredOn(CustodyRight::grantsAssetManagement)
        .containsExactly(new CustodyRight("61509070000", PROPERTY_CUSTODY, VALID, ALIVE));
    server.verify();
  }

  @Test
  void fetchCustodyRightsMapsTheChildsNameCapitalizedFromUppercase() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(jsonPath("$.andmevaljad.hooldusoigused").value(hasItem("TeineIsikEesnimi")))
        .andExpect(jsonPath("$.andmevaljad.hooldusoigused").value(hasItem("TeineIsikPerenimi")))
        .andRespond(
            withSuccess(
                """
                [
                  {
                    "isikukood": "48503150000",
                    "hooldusoigused": [
                      {
                        "liik": { "elemendiKood": "H20", "nimetus": "täielik varahooldusõigus" },
                        "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                        "teineIsikIsikukood": "61509070000",
                        "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" },
                        "teineIsikEesnimi": "SIIM-JÜRI",
                        "teineIsikPerenimi": "JÕEORG"
                      }
                    ]
                  }
                ]
                """,
                APPLICATION_JSON));

    List<CustodyRight> rights = client.fetchCustodyRights(PERSONAL_CODE, MAX_AGE).data();

    assertThat(rights)
        .containsExactly(
            new CustodyRight("61509070000", PROPERTY_CUSTODY, VALID, ALIVE, "Siim-Jüri", "Jõeorg"));
    server.verify();
  }

  @Test
  void fetchCustodyRightsFresh_identifiesTheRequesterAndBypassesTheStore() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(header("X-Road-UserId", REQUESTER))
        .andExpect(jsonPath("$.isikukoodid[0]").value(PERSONAL_CODE))
        .andExpect(jsonPath("$.andmevaljad.hooldusoigused").isNotEmpty())
        .andRespond(withSuccess(custodyResponse(), APPLICATION_JSON));

    List<CustodyRight> rights = client.fetchCustodyRightsFresh(REQUESTER, PERSONAL_CODE).data();

    assertThat(rights).isNotEmpty();
    verify(store, never()).findFresh(any(), any(), any());
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  @Test
  void fetchPersonFresh_identifiesTheRequesterAndBypassesTheStore() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(header("X-Road-UserId", REQUESTER))
        .andExpect(jsonPath("$.isikukoodid[0]").value(PERSONAL_CODE))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPersonFresh(REQUESTER, PERSONAL_CODE).data();

    assertThat(person.personalCode()).isEqualTo(PERSONAL_CODE);
    verify(store, never()).findFresh(any(), any(), any());
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  @Test
  void fetchSelfLooksThePersonUpOnTheirOwnBehalfAndStoresTheResponse() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(header("X-Road-UserId", PERSONAL_CODE))
        .andExpect(jsonPath("$.isikukoodid[0]").value(PERSONAL_CODE))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterResult<PopulationRegisterPerson> result =
        client.fetchSelf(PERSONAL_CODE, MAX_AGE);

    assertThat(result.data().citizenship()).isEqualTo("EE");
    verify(store)
        .save(eq(PERSONAL_CODE), eq(IDENTITY), eq(result.messageId()), eq(rawPersonResponse()));
    server.verify();
  }

  @Test
  void fetchPersonAsksForTheEmailAloneAndStoresTheOneTheRegisterHolds() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(
            jsonPath("$.andmevaljad.isikuKontaktid")
                .value(containsInAnyOrder("Liik", "Tekst", "Staatus")))
        .andExpect(jsonPath("$.kontaktiLiigid").value(contains("K8")))
        .andRespond(
            withSuccess(
                """
                [
                  {
                    "isikukood": "48503150000",
                    "eesnimi": "MARI",
                    "perekonnanimi": "MAASIKAS",
                    "isikuKontaktid": [
                      {
                        "liik": { "elemendiKood": "K8", "nimetus": "E-POST" },
                        "tekst": "laps@example.com"
                      }
                    ]
                  }
                ]
                """,
                APPLICATION_JSON));

    client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE);

    verify(store)
        .save(
            eq(PERSONAL_CODE),
            eq(IDENTITY_WITH_EMAIL),
            any(UUID.class),
            eq(
                List.of(
                    Map.of(
                        "isikukood",
                        PERSONAL_CODE,
                        "eesnimi",
                        "MARI",
                        "perekonnanimi",
                        "MAASIKAS",
                        "isikuKontaktid",
                        List.of(
                            Map.of(
                                "liik",
                                Map.of("elemendiKood", "K8", "nimetus", "E-POST"),
                                "tekst",
                                "laps@example.com"))))));
    server.verify();
  }

  @Test
  void fetchPersonAsksTheRegisterAgainWhenTheStoredIdentityWasFetchedWithoutTheEmail() {
    given(store.findFresh(PERSONAL_CODE, IDENTITY, MAX_AGE))
        .willReturn(Optional.of(new StoredResponse(UUID.randomUUID(), rawPersonResponse())));
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE);

    verify(store)
        .save(eq(PERSONAL_CODE), eq(IDENTITY_WITH_EMAIL), any(UUID.class), eq(rawPersonResponse()));
    server.verify();
  }

  @Test
  void fetchSelfNeverReusesAnIdentityStoredWithTheEmail() {
    given(store.findFresh(PERSONAL_CODE, IDENTITY_WITH_EMAIL, MAX_AGE))
        .willReturn(Optional.of(new StoredResponse(UUID.randomUUID(), rawPersonResponse())));
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchSelf(PERSONAL_CODE, MAX_AGE);

    verify(store).save(eq(PERSONAL_CODE), eq(IDENTITY), any(UUID.class), eq(rawPersonResponse()));
    server.verify();
  }

  @Test
  void fetchSelfLeavesTheGuardiansContactsOut() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(jsonPath("$.andmevaljad.isikuKontaktid").isEmpty())
        .andExpect(jsonPath("$.kontaktiLiigid").doesNotExist())
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchSelf(PERSONAL_CODE, MAX_AGE);

    server.verify();
  }

  @Test
  void fetchPersonFreshLeavesContactsOutBecauseItStoresNothing() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(jsonPath("$.andmevaljad.isikuKontaktid").isEmpty())
        .andExpect(jsonPath("$.kontaktiLiigid").doesNotExist())
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchPersonFresh(REQUESTER, PERSONAL_CODE);

    server.verify();
  }

  @Test
  void custodyLookupsLeaveContactsOut() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(jsonPath("$.andmevaljad.isikuKontaktid").isEmpty())
        .andExpect(jsonPath("$.kontaktiLiigid").doesNotExist())
        .andRespond(withSuccess(custodyResponse(), APPLICATION_JSON));

    client.fetchCustodyRights(PERSONAL_CODE, MAX_AGE);

    server.verify();
  }

  @Test
  void storesTheRawResponseUnderTheSameMessageIdItSentToTheRegister() {
    var sentMessageId = new AtomicReference<String>();
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(request -> sentMessageId.set(request.getHeaders().getFirst("X-Road-Id")))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    UUID messageId = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).messageId();

    assertThat(messageId).hasToString(sentMessageId.get());
    verify(store)
        .save(eq(PERSONAL_CODE), eq(IDENTITY_WITH_EMAIL), eq(messageId), eq(rawPersonResponse()));
    server.verify();
  }

  @Test
  void storesUnmappedFieldsVerbatimSoTheAuditTrailIsComplete() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(
            withSuccess(
                """
                [
                  {
                    "isikukood": "48503150000",
                    "eesnimi": "MARI",
                    "perekonnanimi": "MAASIKAS",
                    "valjaMeieKaardistusest": "alles"
                  }
                ]
                """,
                APPLICATION_JSON));

    client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE);

    verify(store)
        .save(
            eq(PERSONAL_CODE),
            eq(IDENTITY_WITH_EMAIL),
            any(UUID.class),
            eq(
                List.of(
                    Map.of(
                        "isikukood", PERSONAL_CODE,
                        "eesnimi", "MARI",
                        "perekonnanimi", "MAASIKAS",
                        "valjaMeieKaardistusest", "alles"))));
    server.verify();
  }

  @Test
  void reusesAStoredResponseWithoutCallingTheRegister() {
    UUID storedMessageId = UUID.randomUUID();
    given(store.findFresh(PERSONAL_CODE, IDENTITY_WITH_EMAIL, MAX_AGE))
        .willReturn(Optional.of(new StoredResponse(storedMessageId, rawPersonResponse())));

    var result = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE);

    assertThat(result.data().firstName()).isEqualTo("Mari");
    assertThat(result.data().isAlive()).isTrue();
    assertThat(result.messageId()).isEqualTo(storedMessageId);
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  @Test
  void reusesStoredCustodyResponseWithoutCallingTheRegister() {
    given(store.findFresh(PERSONAL_CODE, CUSTODY, MAX_AGE))
        .willReturn(Optional.of(new StoredResponse(UUID.randomUUID(), rawCustodyResponse())));

    List<CustodyRight> rights = client.fetchCustodyRights(PERSONAL_CODE, MAX_AGE).data();

    assertThat(rights)
        .containsExactly(
            new CustodyRight("61509070000", PERSONAL_CUSTODY, VALID, ALIVE),
            new CustodyRight("61509070000", PROPERTY_CUSTODY, VALID, ALIVE));
    server.verify();
  }

  @Test
  void refetchesWhenTheStoredResponseIsEmpty() {
    given(store.findFresh(PERSONAL_CODE, IDENTITY_WITH_EMAIL, MAX_AGE))
        .willReturn(Optional.of(new StoredResponse(UUID.randomUUID(), List.of())));
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person.firstName()).isEqualTo("Mari");
    verify(store)
        .save(eq(PERSONAL_CODE), eq(IDENTITY_WITH_EMAIL), any(UUID.class), eq(rawPersonResponse()));
    server.verify();
  }

  @Test
  void refetchesWhenTheStoredResponseIsMissingRequiredFields() {
    given(store.findFresh(PERSONAL_CODE, IDENTITY_WITH_EMAIL, MAX_AGE))
        .willReturn(
            Optional.of(new StoredResponse(UUID.randomUUID(), List.of(Map.of("eesnimi", "MARI")))));
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person.personalCode()).isEqualTo(PERSONAL_CODE);
    server.verify();
  }

  @Test
  void refetchesWhenTheStoredResponseNoLongerFitsTheCurrentSchema() {
    given(store.findFresh(PERSONAL_CODE, IDENTITY_WITH_EMAIL, MAX_AGE))
        .willReturn(
            Optional.of(
                new StoredResponse(
                    UUID.randomUUID(),
                    List.of(Map.of("isikukood", PERSONAL_CODE, "isikuStaatus", "ELUS")))));
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person.firstName()).isEqualTo("Mari");
    server.verify();
  }

  @Test
  void translatesAnUnparseableRegisterResponseIntoADomainException() {
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(
            withSuccess(
                """
                [{ "isikukood": "48503150000", "isikuStaatus": "ELUS" }]
                """,
                APPLICATION_JSON));

    assertThatThrownBy(() -> client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE))
        .isInstanceOf(PopulationRegisterException.class)
        .hasCauseInstanceOf(JacksonException.class);
    server.verify();
  }

  @Test
  void storesAnEmptyRegisterResponseForTheAuditTrailAndStillFails() {
    server.expect(times(1), requestTo(ISIKUD_URL)).andRespond(withSuccess("[]", APPLICATION_JSON));

    assertThatThrownBy(() -> client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE))
        .isInstanceOf(PopulationRegisterException.class);

    verify(store).save(eq(PERSONAL_CODE), eq(IDENTITY_WITH_EMAIL), any(UUID.class), eq(List.of()));
    server.verify();
  }

  @Test
  void alwaysCallsTheRegisterWhenNoStalenessIsAllowed() {
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchPerson(REQUESTER, PERSONAL_CODE, ZERO);

    verify(store).findFresh(PERSONAL_CODE, IDENTITY_WITH_EMAIL, ZERO);
    server.verify();
  }

  @Test
  void throwsUnavailableWhenServerErrorsPersist() {
    server.expect(times(2), requestTo(ISIKUD_URL)).andRespond(withServerError());

    assertThatThrownBy(() -> client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE))
        .isInstanceOf(PopulationRegisterUnavailable.class);
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  @Test
  void throwsExceptionWithoutRetryOnClientError() {
    server.expect(times(1), requestTo(ISIKUD_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE))
        .isInstanceOf(PopulationRegisterException.class)
        .isNotInstanceOf(PopulationRegisterUnavailable.class);
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  private static List<Map<String, Object>> rawPersonResponse() {
    return List.of(
        Map.of(
            "isikukood",
            PERSONAL_CODE,
            "eesnimi",
            "MARI",
            "perekonnanimi",
            "MAASIKAS",
            "synniKuupaev",
            "1985-03-15",
            "isikuStaatus",
            Map.of("elemendiKood", "E", "nimetus", "ELUS"),
            "pohiKodakondsus",
            Map.of("riik", Map.of("elemendiKood", "233", "nimetus", "EESTI VABARIIK"))));
  }

  private static List<Map<String, Object>> rawCustodyResponse() {
    return List.of(
        Map.of(
            "isikukood",
            PERSONAL_CODE,
            "eesnimi",
            "MARI",
            "perekonnanimi",
            "MAASIKAS",
            "hooldusoigused",
            List.of(
                custody("H10", "täielik isikuhooldusõigus"),
                custody("H20", "täielik varahooldusõigus"))));
  }

  private static Map<String, Object> custody(String typeCode, String typeName) {
    return Map.of(
        "liik", Map.of("elemendiKood", typeCode, "nimetus", typeName),
        "staatus", Map.of("elemendiKood", "H1", "nimetus", "kehtiv"),
        "teineIsikIsikukood", "61509070000",
        "teineIsikOlek", Map.of("elemendiKood", "E", "nimetus", "ELUS"));
  }

  @Test
  void fetchesGuardiansOfAChildQueryingTheChildUnderTheRequesterAndBypassingTheStore() {
    var childCode = "61509070000";
    var otherGuardian = "47101010033";
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("X-Road-UserId", REQUESTER))
        .andExpect(jsonPath("$.isikukoodid[0]").value(childCode))
        .andExpect(jsonPath("$.andmevaljad.hooldusoigused").isNotEmpty())
        .andRespond(withSuccess(guardianResponse(childCode, otherGuardian), APPLICATION_JSON));

    List<Guardian> guardians = client.fetchGuardians(REQUESTER, childCode).data();

    assertThat(guardians)
        .containsExactly(
            new Guardian(REQUESTER, PROPERTY_CUSTODY, VALID, ALIVE, null, null),
            new Guardian(otherGuardian, PROPERTY_CUSTODY, VALID, ALIVE, null, null));
    verify(store, never()).findFresh(any(), any(), any());
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  @Test
  void neverReusesAStoredResponseForAChildSubjectCustodyQuery() {
    // A child's custody record fetched under a DIFFERENT requester must not be served here, so the
    // store is not consulted at all — the requester always makes their own audited call.
    var childCode = "61509070000";
    server
        .expect(times(1), requestTo(ISIKUD_URL))
        .andRespond(withSuccess(guardianResponse(childCode, "47101010033"), APPLICATION_JSON));

    client.fetchGuardians(REQUESTER, childCode);

    verify(store, never()).findFresh(any(), any(), any());
    server.verify();
  }

  @Test
  void skipsGuardianRowsWithoutACounterpartPersonalCode() {
    // An institutional guardian (identified by registry code) has no teineIsikIsikukood — the row
    // is skipped instead of failing the whole listing and losing the valid co-parents.
    var childCode = "61509070000";
    var otherGuardian = "47101010033";
    var responseWithCodelessRow =
        """
        [
          {
            "isikukood": "%s",
            "hooldusoigused": [
              {
                "liik": { "elemendiKood": "H20", "nimetus": "täielik varahooldusõigus" },
                "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" }
              },
              {
                "liik": { "elemendiKood": "H20", "nimetus": "täielik varahooldusõigus" },
                "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                "teineIsikIsikukood": "%s",
                "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" }
              }
            ]
          }
        ]
        """
            .formatted(childCode, otherGuardian);
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(withSuccess(responseWithCodelessRow, APPLICATION_JSON));

    List<Guardian> guardians = client.fetchGuardians(REQUESTER, childCode).data();

    assertThat(guardians)
        .containsExactly(new Guardian(otherGuardian, PROPERTY_CUSTODY, VALID, ALIVE, null, null));
    server.verify();
  }

  private static String guardianResponse(String childCode, String otherGuardian) {
    return """
        [
          {
            "isikukood": "%s",
            "hooldusoigused": [
              {
                "liik": { "elemendiKood": "H20", "nimetus": "täielik varahooldusõigus" },
                "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                "teineIsikIsikukood": "%s",
                "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" }
              },
              {
                "liik": { "elemendiKood": "H20", "nimetus": "täielik varahooldusõigus" },
                "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                "teineIsikIsikukood": "%s",
                "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" }
              }
            ]
          }
        ]
        """
        .formatted(childCode, REQUESTER, otherGuardian);
  }

  private static String personResponse() {
    return """
        [
          {
            "isikukood": "48503150000",
            "eesnimi": "MARI",
            "perekonnanimi": "MAASIKAS",
            "synniKuupaev": "1985-03-15",
            "isikuStaatus": { "elemendiKood": "E", "nimetus": "ELUS" },
            "pohiKodakondsus": { "riik": { "elemendiKood": "233", "nimetus": "EESTI VABARIIK" } }
          }
        ]
        """;
  }

  private static String custodyResponse() {
    return """
        [
          {
            "isikukood": "48503150000",
            "eesnimi": "MARI",
            "perekonnanimi": "MAASIKAS",
            "hooldusoigused": [
              {
                "liik": { "elemendiKood": "H10", "nimetus": "täielik isikuhooldusõigus" },
                "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                "teineIsikIsikukood": "61509070000",
                "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" }
              },
              {
                "liik": { "elemendiKood": "H20", "nimetus": "täielik varahooldusõigus" },
                "staatus": { "elemendiKood": "H1", "nimetus": "kehtiv" },
                "teineIsikIsikukood": "61509070000",
                "teineIsikOlek": { "elemendiKood": "E", "nimetus": "ELUS" }
              }
            ]
          }
        ]
        """;
  }

  @Configuration
  static class TestConfig {

    @Bean
    RestClient.Builder populationRegisterRestClientBuilder() {
      return RestClient.builder().baseUrl(BASE_URL);
    }

    @Bean
    MockRestServiceServer mockRestServiceServer(RestClient.Builder builder) {
      return MockRestServiceServer.bindTo(builder).build();
    }

    @Bean
    RestClient populationRegisterRestClient(
        RestClient.Builder builder, MockRestServiceServer mockServer) {
      return builder.build();
    }

    @Bean
    RetryTemplate populationRegisterRetryTemplate() {
      var policy =
          RetryPolicy.builder()
              .includes(HttpServerErrorException.class, ResourceAccessException.class)
              .excludes(HttpClientErrorException.class)
              .maxRetries(1)
              .delay(Duration.ofMillis(1))
              .multiplier(1)
              .maxDelay(Duration.ofMillis(1))
              .build();
      return new RetryTemplate(policy);
    }

    @Bean
    PopulationRegisterProperties populationRegisterProperties() {
      return new PopulationRegisterProperties(BASE_URL, CLIENT_ID);
    }

    @Bean
    PopulationRegisterResponseStore populationRegisterResponseStore() {
      return mock(PopulationRegisterResponseStore.class);
    }

    @Bean
    JsonMapper jsonMapper() {
      return JsonMapper.builder().build();
    }

    @Bean
    Clock clock() {
      return TestClockHolder.clock;
    }

    @Bean
    RestPopulationRegisterClient restPopulationRegisterClient(
        RestClient populationRegisterRestClient,
        RetryTemplate populationRegisterRetryTemplate,
        PopulationRegisterProperties populationRegisterProperties,
        PopulationRegisterResponseStore store,
        JsonMapper jsonMapper,
        Clock clock) {
      return new RestPopulationRegisterClient(
          populationRegisterRestClient,
          populationRegisterRetryTemplate,
          populationRegisterProperties,
          store,
          jsonMapper,
          clock);
    }
  }

  @Test
  void fetchPersonRequestsAndMapsEveryValidCitizenship() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(jsonPath("$.andmevaljad.kodakondsused").value(hasItem("Riik")))
        .andRespond(
            withSuccess(
                """
                [
                  {
                    "isikukood": "48503150000",
                    "eesnimi": "MARI",
                    "perekonnanimi": "MAASIKAS",
                    "isikuStaatus": { "elemendiKood": "E", "nimetus": "ELUS" },
                    "pohiKodakondsus": { "riik": { "elemendiKood": "233", "nimetus": "EESTI" } },
                    "kodakondsused": [
                      { "riik": { "elemendiKood": "233", "nimetus": "EESTI" } },
                      { "riik": { "elemendiKood": "643", "nimetus": "VENEMAA" } }
                    ]
                  }
                ]
                """,
                APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person.citizenship()).isEqualTo("EE");
    assertThat(person.citizenships()).containsExactly("EE", "RU");
    server.verify();
  }

  @Test
  void dropsCitizenshipCodesTheRegisterMapDoesNotKnow() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(
            withSuccess(
                """
                [
                  {
                    "isikukood": "48503150000",
                    "eesnimi": "MARI",
                    "perekonnanimi": "MAASIKAS",
                    "isikuStaatus": { "elemendiKood": "E", "nimetus": "ELUS" },
                    "pohiKodakondsus": { "riik": { "elemendiKood": "999", "nimetus": "TUNDMATU" } },
                    "kodakondsused": [
                      { "riik": { "elemendiKood": "999", "nimetus": "TUNDMATU" } },
                      { "riik": { "elemendiKood": "643", "nimetus": "VENEMAA" } }
                    ]
                  }
                ]
                """,
                APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person.citizenship()).isNull();
    assertThat(person.citizenships()).containsExactly("RU");
    server.verify();
  }

  @Test
  void residenceLookupAsksForTheCountryOfTheValidResidenceAloneAndStoresNothing() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(header("X-Road-UserId", REQUESTER))
        .andExpect(jsonPath("$.isikukoodid[0]").value(PERSONAL_CODE))
        .andExpect(
            jsonPath("$.andmevaljad.isikuAadressid")
                .value(containsInAnyOrder("Riik", "Liik", "Staatus")))
        .andExpect(jsonPath("$.aadressiLiigid").value(contains("A1")))
        .andExpect(jsonPath("$.aadressiStaatused").value(contains("AK1")))
        .andExpect(jsonPath("$.andmevaljad.kodakondsused").value(contains("Riik")))
        .andExpect(jsonPath("$.andmevaljad.isikuKontaktid").isEmpty())
        .andRespond(withSuccess(residentResponse("643", "A1", "AK1"), APPLICATION_JSON));

    ResidentPerson resident = client.fetchPersonWithResidenceFresh(REQUESTER, PERSONAL_CODE).data();

    assertThat(resident.residenceCountry()).isEqualTo("RU");
    assertThat(resident.person().citizenships()).containsExactly("EE");
    verify(store, never()).save(any(), any(), any(), any());
    server.verify();
  }

  @Test
  void otherLookupsNeverAskForAnAddress() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andExpect(jsonPath("$.andmevaljad.isikuAadressid").isEmpty())
        .andExpect(jsonPath("$.aadressiLiigid").doesNotExist())
        .andExpect(jsonPath("$.aadressiStaatused").doesNotExist())
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    client.fetchPersonFresh(REQUESTER, PERSONAL_CODE);

    server.verify();
  }

  @ParameterizedTest
  @CsvSource({
    "643, A9, AK1",
    "643, A1, AK2",
  })
  void leavesTheResidenceUnknownWhereTheRegisterNamesNoCountryOfAValidResidence(
      String country, String type, String status) {
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(withSuccess(residentResponse(country, type, status), APPLICATION_JSON));

    ResidentPerson resident = client.fetchPersonWithResidenceFresh(REQUESTER, PERSONAL_CODE).data();

    assertThat(resident.residenceCountry()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"999", "RIIK"})
  void failsWhereTheRegistersResidenceIsNoKnownCountry(String country) {
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(withSuccess(residentResponse(country, "A1", "AK1"), APPLICATION_JSON));

    assertThatThrownBy(() -> client.fetchPersonWithResidenceFresh(REQUESTER, PERSONAL_CODE))
        .isInstanceOf(PopulationRegisterException.class)
        .hasMessageContaining(country)
        .hasMessageNotContaining(PERSONAL_CODE);
  }

  @Test
  void leavesTheResidenceUnknownWhereTheRegisterReturnsNoAddress() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    ResidentPerson resident = client.fetchPersonWithResidenceFresh(REQUESTER, PERSONAL_CODE).data();

    assertThat(resident.residenceCountry()).isNull();
    assertThat(resident.person().citizenships()).containsExactly("EE");
  }

  @Test
  void logsTheFieldsTheRegisterWithheld() {
    var logged = new ListAppender<ILoggingEvent>();
    var logger = (Logger) LoggerFactory.getLogger(RestPopulationRegisterClient.class);
    logged.start();
    logger.addAppender(logged);
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(
            withSuccess(personResponse(), APPLICATION_JSON)
                .headers(notAllowedFields("IsikuAadressid.Riik")));

    client.fetchPersonWithResidenceFresh(REQUESTER, PERSONAL_CODE);
    logger.detachAppender(logged);

    assertThat(logged.list)
        .filteredOn(event -> event.getLevel() == WARN)
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getFormattedMessage())
                    .contains("IsikuAadressid.Riik")
                    .doesNotContain(PERSONAL_CODE));
  }

  private static HttpHeaders notAllowedFields(String fields) {
    var headers = new HttpHeaders();
    headers.add("Not-Allowed-Fields", fields);
    return headers;
  }

  private static String residentResponse(String country, String type, String status) {
    return """
        [
          {
            "isikukood": "48503150000",
            "eesnimi": "MARI",
            "perekonnanimi": "MAASIKAS",
            "isikuStaatus": { "elemendiKood": "E", "nimetus": "ELUS" },
            "pohiKodakondsus": { "riik": { "elemendiKood": "233", "nimetus": "EESTI VABARIIK" } },
            "isikuAadressid": [
              {
                "riik": { "kood": "%s", "nimetus": "RIIK" },
                "liik": { "kood": "ISIKUAADRESSI_LIIK", "elemendiKood": "%s" },
                "staatus": { "kood": "ISIKUAADRESSI_STAATUS", "elemendiKood": "%s" }
              }
            ]
          }
        ]
        """
        .formatted(country, type, status);
  }

  @Test
  void keepsTheMainCitizenshipWhenTheRegisterListsNoValidOnes() {
    server
        .expect(requestTo(ISIKUD_URL))
        .andRespond(withSuccess(personResponse(), APPLICATION_JSON));

    PopulationRegisterPerson person = client.fetchPerson(REQUESTER, PERSONAL_CODE, MAX_AGE).data();

    assertThat(person.citizenships()).containsExactly("EE");
    server.verify();
  }
}
