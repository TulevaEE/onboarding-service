package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TechnicalBreachController.class)
@TestPropertySource(
    properties = {
      "admin.api-token=valid-token",
      "admin.operator-tokens.operator-7=operator-7-token"
    })
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
class TechnicalBreachControllerTest {

  private static final String ISIN = "IE00BFG1TM61";
  private static final StatedOperator THE_DASHBOARDS_STATED_PERSON =
      new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1");

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TechnicalBreachMarks technicalBreachMarks;

  @Test
  void aBreachIsMarkedTechnicalAsTheDashboardsStatedPerson() throws Exception {
    var request = new MarkTechnicalBreachRequest(POSITION_LIMIT, ISIN, "Index price late");
    given(technicalBreachMarks.mark(10L, request, "operator@tuleva.ee"))
        .willReturn(
            new TechnicalBreach(
                POSITION_LIMIT,
                ISIN,
                "Index price late",
                "operator@tuleva.ee",
                Instant.parse("2026-12-09T09:00:00Z")));

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/technical-breaches")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"kind": "POSITION_LIMIT", "isin": "IE00BFG1TM61", "reason": "Index price late"}
                    """))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"kind": "POSITION_LIMIT", "isin": "IE00BFG1TM61",
                     "reason": "Index price late", "markedBy": "operator@tuleva.ee",
                     "markedAt": "2026-12-09T09:00:00Z"}
                    """,
                    JsonCompareMode.STRICT));
  }

  @Test
  void aMarkWithoutAReason_isABadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/technical-breaches")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"kind": "CASH_AFTER_TRADES", "reason": " "}
                    """))
        .andExpect(status().isBadRequest());

    then(technicalBreachMarks).shouldHaveNoInteractions();
  }

  @Test
  void aMarkOfNoBreachOfTheCalculation_isAConflict() throws Exception {
    var request = new MarkTechnicalBreachRequest(CASH_AFTER_TRADES, null, "Late report");
    given(technicalBreachMarks.mark(10L, request, "operator-7"))
        .willThrow(new TransactionBatchRefusedException("No such breach: batchId=10"));

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/technical-breaches")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"kind": "CASH_AFTER_TRADES", "reason": "Late report"}
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void theSharedAdminToken_cannotMarkABreachTechnical() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/technical-breaches")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"kind": "CASH_AFTER_TRADES", "reason": "Late report"}
                    """))
        .andExpect(status().isForbidden());

    then(technicalBreachMarks).shouldHaveNoInteractions();
  }
}
