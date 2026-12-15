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
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(BreachMarkController.class)
@TestPropertySource(
    properties = {
      "admin.api-token=valid-token",
      "admin.operator-tokens.operator-7=operator-7-token"
    })
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
class BreachMarkControllerTest {

  private static final String ISIN = "IE00BFG1TM61";
  private static final LocalDate REBALANCE_ON = LocalDate.of(2026, 12, 11);
  private static final String REAL_BREACH =
      """
      {"isin": "IE00BFG1TM61", "reason": "The payout goes first", "rebalanceOn": "2026-12-11"}
      """;
  private static final StatedOperator THE_DASHBOARDS_STATED_PERSON =
      new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1");

  @Autowired private MockMvc mockMvc;

  @MockitoBean private BreachMarks breachMarks;

  @Test
  void aBreachIsMarkedTechnicalAsTheDashboardsStatedPerson() throws Exception {
    var request = new MarkTechnicalBreachRequest(POSITION_LIMIT, ISIN, "Index price late");
    given(breachMarks.markTechnical(10L, request, "operator@tuleva.ee"))
        .willReturn(
            BreachMark.technical(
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
                    {"type": "TECHNICAL", "kind": "POSITION_LIMIT", "isin": "IE00BFG1TM61",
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

    then(breachMarks).shouldHaveNoInteractions();
  }

  @Test
  void aMarkOfNoBreachOfTheCalculation_isAConflict() throws Exception {
    var request = new MarkTechnicalBreachRequest(CASH_AFTER_TRADES, null, "Late report");
    given(breachMarks.markTechnical(10L, request, "operator-7"))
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

    then(breachMarks).shouldHaveNoInteractions();
  }

  @Test
  void aRealBreachIsMarkedWithTheDayItsRebalanceFollows_asTheDashboardsStatedPerson()
      throws Exception {
    var request = new MarkRealBreachRequest(ISIN, "The payout goes first", REBALANCE_ON);
    given(breachMarks.markReal(10L, request, "operator@tuleva.ee"))
        .willReturn(
            BreachMark.realWithRebalanceOn(
                REBALANCE_ON,
                new RebalanceDeadline(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 11)),
                ISIN,
                "The payout goes first",
                "operator@tuleva.ee",
                Instant.parse("2026-12-09T09:00:00Z")));

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/real-breaches")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(REAL_BREACH))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"type": "REAL_REBALANCE_FOLLOWS", "kind": "POSITION_LIMIT",
                     "isin": "IE00BFG1TM61", "reason": "The payout goes first",
                     "firstDetectedOn": "2026-12-09", "rebalanceDueOn": "2026-12-11",
                     "rebalanceOn": "2026-12-11", "markedBy": "operator@tuleva.ee",
                     "markedAt": "2026-12-09T09:00:00Z"}
                    """,
                    JsonCompareMode.STRICT));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        """
        {"isin": "IE00BFG1TM61", "reason": " ", "rebalanceOn": "2026-12-11"}
        """,
        """
        {"isin": "IE00BFG1TM61", "reason": "The payout goes first"}
        """,
        """
        {"reason": "The payout goes first", "rebalanceOn": "2026-12-11"}
        """
      })
  void aRealBreachWithoutAReasonARebalanceDayOrAnIsin_isABadRequest(String body) throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/real-breaches")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    then(breachMarks).shouldHaveNoInteractions();
  }

  @Test
  void aRefusedRealBreachMark_isAConflict() throws Exception {
    given(
            breachMarks.markReal(
                10L,
                new MarkRealBreachRequest(ISIN, "The payout goes first", REBALANCE_ON),
                "operator-7"))
        .willThrow(new TransactionBatchRefusedException("The batch buys it: batchId=10"));

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/real-breaches")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(REAL_BREACH))
        .andExpect(status().isConflict());
  }

  @Test
  void theSharedAdminToken_cannotMarkARealBreach() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/real-breaches")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(REAL_BREACH))
        .andExpect(status().isForbidden());

    then(breachMarks).shouldHaveNoInteractions();
  }
}
