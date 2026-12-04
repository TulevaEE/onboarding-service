package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.DeskConfirmation.DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.Actor.TokenOperator;
import java.time.Instant;
import java.util.List;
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
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(OrderEmailController.class)
@TestPropertySource(
    properties = {
      "admin.api-token=valid-token",
      "admin.operator-tokens.operator-7=operator-7-token"
    })
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
class OrderEmailControllerTest {

  private static final StatedOperator STATED =
      new StatedOperator("staff1@tuleva.ee", "Fund Manager", "statement-1");
  private static final StatementOperator THE_STATED_PERSON =
      new StatementOperator("staff1@tuleva.ee", "Fund Manager", "statement-1");

  @Autowired private MockMvc mockMvc;

  @MockitoBean private SentOrderEmails sentOrderEmails;

  private static OrderEmailResponse sentAgain() {
    return new OrderEmailResponse(
        7L,
        41L,
        "FT",
        "SENT",
        Instant.parse("2026-11-02T09:10:00Z"),
        "staff1@tuleva.ee",
        2,
        null,
        null,
        List.of(
            new OrderEmailResponse.Recipient(
                "desk@ft.example", "TO", "m-1", "sent", null, null, null, null)));
  }

  @Test
  void sendAgain_sendsTheEmailAgainFromTheStatedPersonOnTheDesksWord() throws Exception {
    given(sentOrderEmails.sendAgain(7L, DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE, THE_STATED_PERSON))
        .willReturn(sentAgain());

    mockMvc
        .perform(
            post("/admin/order-emails/7/send-again")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, STATED)
                .contentType(APPLICATION_JSON)
                .content("{\"deskConfirmation\": \"DESK_SAYS_THE_ORDERS_DID_NOT_ARRIVE\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(7))
        .andExpect(jsonPath("$.status").value("SENT"))
        .andExpect(jsonPath("$.attempt").value(2))
        .andExpect(jsonPath("$.recipients[0].mandrillMessageId").value("m-1"));
  }

  @Test
  void sendAgain_withoutTheDesksWord_byToken() throws Exception {
    given(sentOrderEmails.sendAgain(7L, null, new TokenOperator("operator-7")))
        .willReturn(sentAgain());

    mockMvc
        .perform(
            post("/admin/order-emails/7/send-again")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk());
  }

  @Test
  void sendAgain_whileTheEmailIsBeingSent_conflicts() throws Exception {
    given(sentOrderEmails.sendAgain(7L, null, THE_STATED_PERSON))
        .willThrow(new ResponseStatusException(CONFLICT, "being sent"));

    mockMvc
        .perform(
            post("/admin/order-emails/7/send-again")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, STATED)
                .contentType(APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isConflict());
  }

  @Test
  void sendAgain_withNeitherATokenNorAStatedPerson_isUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/order-emails/7/send-again")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());

    then(sentOrderEmails).shouldHaveNoInteractions();
  }

  @Test
  void markSent_recordsTheNoteThatShowsTheEmailWent() throws Exception {
    given(sentOrderEmails.markSentByHand(7L, "desk confirmed by phone at 11:05", THE_STATED_PERSON))
        .willReturn(sentAgain());

    mockMvc
        .perform(
            post("/admin/order-emails/7/mark-sent")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, STATED)
                .contentType(APPLICATION_JSON)
                .content("{\"note\": \"desk confirmed by phone at 11:05\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(7));
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"note\": \"\"}", "{\"note\": \"   \"}"})
  void markSent_withoutANote_isRejected(String body) throws Exception {
    mockMvc
        .perform(
            post("/admin/order-emails/7/mark-sent")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, STATED)
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    then(sentOrderEmails).shouldHaveNoInteractions();
  }

  @Test
  void filesToSender_sendsTheConfirmedFilesToTheStatedPersonsOwnAddress() throws Exception {
    given(sentOrderEmails.sendFilesToTheSender(7L, null, THE_STATED_PERSON))
        .willReturn(new FilesToSenderResponse(7L, "staff1@tuleva.ee", "SENT", null));

    mockMvc
        .perform(
            post("/admin/order-emails/7/files-to-sender")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, STATED)
                .contentType(APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sentTo").value("staff1@tuleva.ee"))
        .andExpect(jsonPath("$.outcome").value("SENT"));
  }

  @Test
  void uuidFile_isDownloadedUnderItsGasName() throws Exception {
    given(sentOrderEmails.uuidFile(9L, THE_STATED_PERSON))
        .willReturn(
            new OrderEmailFile(
                "Tehingud_UUID_20261102_1058_2.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[] {7, 8}));

    mockMvc
        .perform(
            get("/admin/order-emails/9/uuid-file").requestAttr(StatedOperator.ATTRIBUTE, STATED))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"Tehingud_UUID_20261102_1058_2.xlsx\""))
        .andExpect(content().bytes(new byte[] {7, 8}));
  }
}
