package ee.tuleva.onboarding.party.admin;

import static java.util.stream.Collectors.joining;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.json.JsonCompareMode.STRICT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.AmlServiceTokenValidator;
import ee.tuleva.onboarding.party.RegisterPersonLookup;
import ee.tuleva.onboarding.party.RegisterPersonLookupFailed;
import ee.tuleva.onboarding.party.RegisterPersonLookupService;
import ee.tuleva.onboarding.party.RegisterResidentLookup;
import ee.tuleva.onboarding.populationregister.StoredCitizenships;
import ee.tuleva.onboarding.populationregister.StoredCitizenshipsReader;
import ee.tuleva.onboarding.populationregister.StoredName;
import ee.tuleva.onboarding.populationregister.StoredNamesReader;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(RegisterPersonLookupController.class)
@Import(AmlServiceTokenValidator.class)
@TestPropertySource(properties = "aml-service.api-token=aml-service-token")
@WithMockUser
class RegisterPersonLookupControllerTest {

  private static final String REQUESTER = "38812121215";
  private static final String PERSON = "60001019906";
  private static final String REQUEST =
      """
      {"requesterPersonalCode": "38812121215", "personalCode": "60001019906"}
      """;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private RegisterPersonLookupService registerPersonLookupService;
  @MockitoBean private StoredCitizenshipsReader storedCitizenshipsReader;
  @MockitoBean private StoredNamesReader storedNamesReader;

  @Test
  void answersThePersonsCitizenshipsAndTheRegisterMessageTheyCameIn() throws Exception {
    given(registerPersonLookupService.lookUp(REQUESTER, PERSON))
        .willReturn(
            new RegisterPersonLookup(
                List.of("EE", "FI"),
                List.of("999"),
                UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11")));

    lookUp("aml-service-token", REQUEST)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"citizenships": ["EE", "FI"], "unmappedCitizenshipCodes": ["999"],
                     "messageId": "5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11"}
                    """));
  }

  @Test
  void answersAResidentsCitizenshipsAndResidenceCountryNullWhereUnknown() throws Exception {
    var messageId = UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11");
    given(registerPersonLookupService.lookUpWithResidence(REQUESTER, PERSON))
        .willReturn(new RegisterResidentLookup(List.of("EE"), List.of("999"), "LV", messageId))
        .willReturn(new RegisterResidentLookup(List.of("EE"), List.of("999"), null, messageId));

    lookUpWithResidence("aml-service-token", REQUEST)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"citizenships": ["EE"], "unmappedCitizenshipCodes": ["999"],
                     "residenceCountry": "LV",
                     "messageId": "5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11"}
                    """));
    lookUpWithResidence("aml-service-token", REQUEST)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.residenceCountry").value(nullValue()));
  }

  @Test
  void refusesAResidenceLookupWithoutTheAmlServicesToken() throws Exception {
    lookUpWithResidence("someone-else", REQUEST).andExpect(status().isUnauthorized());

    verifyNoInteractions(registerPersonLookupService);
  }

  @Test
  void refusesAResidenceLookupOfACodeThatIsNotAValidPersonalCode() throws Exception {
    lookUpWithResidence(
            "aml-service-token",
            """
            {"requesterPersonalCode": "38812121215", "personalCode": "38888888888"}
            """)
        .andExpect(status().isBadRequest());

    verifyNoInteractions(registerPersonLookupService);
  }

  @Test
  void refusesACallerWithoutTheAmlServicesToken() throws Exception {
    lookUp("someone-else", REQUEST).andExpect(status().isUnauthorized());

    verifyNoInteractions(registerPersonLookupService);
  }

  @Test
  void answersTheCountriesOfTheCodesThatAreKnown() throws Exception {
    postTo(
            "/admin/aml-service/country-codes",
            "aml-service-token",
            """
            {"codes": ["643", "999", "EST"]}
            """)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"643": "RU", "EST": "EE"}
                    """,
                    STRICT));
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"codes\": []}", "{}", "{\"codes\": [null]}"})
  void refusesCountryCodesWithoutACode(String request) throws Exception {
    postTo("/admin/aml-service/country-codes", "aml-service-token", request)
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        """
        {"requesterPersonalCode": "38812121215", "personalCode": "38888888888"}
        """,
        """
        {"requesterPersonalCode": "38888888888", "personalCode": "60001019906"}
        """,
        """
        {"personalCode": "60001019906"}
        """
      })
  void refusesCodesThatAreNotValidPersonalCodes(String request) throws Exception {
    lookUp("aml-service-token", request).andExpect(status().isBadRequest());

    verifyNoInteractions(registerPersonLookupService);
  }

  @Test
  void answersBadGatewayWhenTheRegisterDoesNotAnswer() throws Exception {
    given(registerPersonLookupService.lookUp(REQUESTER, PERSON))
        .willThrow(new RegisterPersonLookupFailed());

    lookUp("aml-service-token", REQUEST).andExpect(status().isBadGateway());
  }

  @Test
  void answersStoredCitizenshipsWithTheTimeTheyWereAnswered() throws Exception {
    given(storedCitizenshipsReader.latestFullListsOf(List.of(PERSON, REQUESTER)))
        .willReturn(
            List.of(
                new StoredCitizenships(
                    PERSON,
                    List.of("EE", "FI"),
                    UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11"),
                    Instant.parse("2026-09-01T08:15:30Z"))));

    stored(
            "aml-service-token",
            """
            {"personalCodes": ["60001019906", "38812121215"]}
            """)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"personalCode": "60001019906", "citizenships": ["EE", "FI"],
                      "messageId": "5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11",
                      "answeredAt": "2026-09-01T08:15:30Z"}]
                    """,
                    STRICT));
    verifyNoInteractions(registerPersonLookupService);
  }

  @Test
  void refusesStoredCitizenshipsWithoutTheAmlServicesToken() throws Exception {
    stored(
            "someone-else",
            """
            {"personalCodes": ["60001019906"]}
            """)
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(storedCitizenshipsReader);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        """
        {"personalCodes": []}
        """,
        "{}"
      })
  void refusesStoredCitizenshipsOfNoOne(String request) throws Exception {
    stored("aml-service-token", request).andExpect(status().isBadRequest());

    verifyNoInteractions(storedCitizenshipsReader);
  }

  @Test
  void refusesStoredCitizenshipsOfMoreThanAThousandPeopleAtOnce() throws Exception {
    stored("aml-service-token", requestOf(1000)).andExpect(status().isOk());
    stored("aml-service-token", requestOf(1001)).andExpect(status().isBadRequest());
  }

  @Test
  void answersStoredNames() throws Exception {
    given(storedNamesReader.latestOf(List.of(PERSON, REQUESTER)))
        .willReturn(List.of(new StoredName(PERSON, "Mari", "Tamm")));

    storedNames(
            "aml-service-token",
            """
            {"personalCodes": ["60001019906", "38812121215"]}
            """)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"personalCode": "60001019906", "firstName": "Mari", "lastName": "Tamm"}]
                    """,
                    STRICT));
    verifyNoInteractions(registerPersonLookupService);
  }

  @Test
  void refusesStoredNamesWithoutTheAmlServicesToken() throws Exception {
    storedNames("someone-else", requestOf(1)).andExpect(status().isUnauthorized());

    verifyNoInteractions(storedNamesReader);
  }

  @Test
  void refusesStoredNamesOfNoOneAndOfMoreThanAThousandPeopleAtOnce() throws Exception {
    storedNames("aml-service-token", requestOf(0)).andExpect(status().isBadRequest());
    storedNames("aml-service-token", requestOf(1001)).andExpect(status().isBadRequest());

    verifyNoInteractions(storedNamesReader);
  }

  private static String requestOf(int count) {
    return Collections.nCopies(count, "\"60001019906\"").stream()
        .collect(joining(",", "{\"personalCodes\": [", "]}"));
  }

  private ResultActions stored(String token, String request) throws Exception {
    return postTo("/admin/aml-service/person-lookups/stored", token, request);
  }

  private ResultActions storedNames(String token, String request) throws Exception {
    return postTo("/admin/aml-service/person-lookups/stored-names", token, request);
  }

  private ResultActions lookUp(String token, String request) throws Exception {
    return postTo("/admin/aml-service/person-lookups", token, request);
  }

  private ResultActions lookUpWithResidence(String token, String request) throws Exception {
    return postTo("/admin/aml-service/person-lookups/with-residence", token, request);
  }

  private ResultActions postTo(String path, String token, String request) throws Exception {
    return mockMvc.perform(
        post(path)
            .with(csrf())
            .header("Authorization", "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .content(request));
  }
}
