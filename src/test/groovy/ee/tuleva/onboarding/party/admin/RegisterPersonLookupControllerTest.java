package ee.tuleva.onboarding.party.admin;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.AmlServiceTokenValidator;
import ee.tuleva.onboarding.party.RegisterPersonLookup;
import ee.tuleva.onboarding.party.RegisterPersonLookupFailed;
import ee.tuleva.onboarding.party.RegisterPersonLookupService;
import ee.tuleva.onboarding.party.RegisterResidentLookup;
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

  @Test
  void answersThePersonsCitizenshipsAndTheRegisterMessageTheyCameIn() throws Exception {
    given(registerPersonLookupService.lookUp(REQUESTER, PERSON))
        .willReturn(
            new RegisterPersonLookup(
                List.of("EE", "FI"), UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11")));

    lookUp("aml-service-token", REQUEST)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"citizenships": ["EE", "FI"],
                     "messageId": "5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11"}
                    """));
  }

  @Test
  void answersAResidentsCitizenshipsAndResidenceCountryNullWhereUnknown() throws Exception {
    var messageId = UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11");
    given(registerPersonLookupService.lookUpWithResidence(REQUESTER, PERSON))
        .willReturn(new RegisterResidentLookup(List.of("EE"), "LV", messageId))
        .willReturn(new RegisterResidentLookup(List.of("EE"), null, messageId));

    lookUpWithResidence("aml-service-token", REQUEST)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"citizenships": ["EE"], "residenceCountry": "LV",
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
