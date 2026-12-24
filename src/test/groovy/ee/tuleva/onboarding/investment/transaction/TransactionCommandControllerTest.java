package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.BatchStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.CommandStatus.CALCULATED;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.DRAFT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailDraft;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(TransactionCommandController.class)
@TestPropertySource(
    properties = {
      "admin.api-token=valid-token",
      "admin.operator-tokens.operator-7=operator-7-token"
    })
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
class TransactionCommandControllerTest {

  private static final LocalDate AS_OF_DATE = LocalDate.parse("2026-06-10");
  private static final UUID ORDER_UUID = UUID.fromString("3f29c4a7-1f7e-4b46-9c20-1111aaaa2222");
  private static final StatedOperator THE_DASHBOARDS_STATED_PERSON =
      new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1");
  private static final Actor THE_STATED_OPERATOR =
      new StatementOperator("operator@tuleva.ee", "Test Operator", "statement-1");
  private static final Actor SHARED_TOKEN_HOLDER = new TokenOperator("shared-admin-token");
  private static final Actor OPERATOR_7 = new TokenOperator("operator-7");

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TransactionAdminService adminService;
  @MockitoBean private DayFilesPreviewService previewService;
  @MockitoBean private TransactionCommandRunner commandRunner;

  private static TransactionOrderResponse orderResponse() {
    return orderResponse(OrderType.MOC);
  }

  private static TransactionOrderResponse orderResponse(OrderType orderType) {
    return new TransactionOrderResponse(
        100L,
        "IE00BFG1TM61",
        BUY,
        ETF,
        new BigDecimal("1000.00"),
        new BigDecimal("8.500000"),
        SEB,
        DRAFT,
        orderType,
        ORDER_UUID,
        null,
        "operator note");
  }

  private static TransactionCommandResponse commandResponse() {
    return new TransactionCommandResponse(
        1L,
        TUK75,
        REBALANCE,
        AS_OF_DATE,
        CALCULATED,
        null,
        List.of(),
        10L,
        null,
        null,
        List.of(),
        List.of(),
        null,
        PriceDateRule.FRESHEST_PER_INSTRUMENT,
        List.of(),
        List.of(),
        List.of(orderResponse()),
        null,
        null);
  }

  private static TransactionBatchResponse batchResponse() {
    return new TransactionBatchResponse(
        10L,
        TUK75,
        SENT,
        3L,
        "system",
        Instant.parse("2026-06-10T09:00:00Z"),
        List.of("sebEtfXlsx", "xlsxExport"),
        Map.of("sebEtfXlsx", "https://drive.google.com/file/d/abc"),
        List.of(orderResponse()),
        Map.of("summary", Map.of("tradeCount", 1)));
  }

  @Test
  void createCommand_withValidToken_processesSynchronouslyAndReturnsResult() throws Exception {
    given(
            commandRunner.createAndProcess(
                new CreateTransactionCommandRequest(
                    TUK75,
                    REBALANCE,
                    AS_OF_DATE,
                    Map.of("IE00BFG1TM61", "1000.00"),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null),
                SHARED_TOKEN_HOLDER))
        .willReturn(commandResponse());

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {
                      "fund": "TUK75",
                      "mode": "REBALANCE",
                      "asOfDate": "2026-06-10",
                      "manualAdjustments": {"IE00BFG1TM61": "1000.00"}
                    }
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(1))
        .andExpect(jsonPath("$.fund").value("TUK75"))
        .andExpect(jsonPath("$.status").value("CALCULATED"))
        .andExpect(jsonPath("$.batchId").value(10))
        .andExpect(jsonPath("$.orders[0].instrumentIsin").value("IE00BFG1TM61"))
        .andExpect(jsonPath("$.orders[0].orderAmount").value(1000.00));
  }

  @Test
  void createCommand_aFundStoppedByItsInputGates_answersWithEachFailuresKindReasonAndDetails()
      throws Exception {
    given(
            commandRunner.createAndProcess(
                CreateTransactionCommandRequest.withOnlyCash(TUK75, REBALANCE, AS_OF_DATE, null),
                SHARED_TOKEN_HOLDER))
        .willReturn(
            new TransactionCommandResponse(
                1L,
                TUK75,
                REBALANCE,
                AS_OF_DATE,
                CommandStatus.FAILED,
                "Trade prep inputs missing or stale, no DRAFT made",
                List.of(
                    new GateFailure(
                        InputGateFailureKind.MISSING_R45,
                        "R45 2026-06-10 puudub (viimane 2026-06-09): lae R45 EPIS-ist",
                        Map.of(
                            "reportTypes", List.of("R45"),
                            "reportDate", "2026-06-10",
                            "latestReportDate", "2026-06-09"))),
                null,
                null,
                null,
                List.of(),
                List.of(),
                null,
                PriceDateRule.FRESHEST_PER_INSTRUMENT,
                List.of(),
                List.of(),
                List.of(),
                null,
                null));

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"status": "FAILED",
                     "inputGateFailures": [
                       {"kind": "MISSING_R45",
                        "reason": "R45 2026-06-10 puudub (viimane 2026-06-09): lae R45 EPIS-ist",
                        "details": {"reportTypes": ["R45"],
                                    "reportDate": "2026-06-10",
                                    "latestReportDate": "2026-06-09"}}]}
                    """));
  }

  @Test
  void createCommand_passesAdminActorToService() throws Exception {
    given(
            commandRunner.createAndProcess(
                new CreateTransactionCommandRequest(
                    TUK75, REBALANCE, AS_OF_DATE, null, null, null, null, null, null, null, null),
                OPERATOR_7))
        .willReturn(commandResponse());

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isOk());

    then(commandRunner)
        .should()
        .createAndProcess(
            new CreateTransactionCommandRequest(
                TUK75, REBALANCE, AS_OF_DATE, null, null, null, null, null, null, null, null),
            OPERATOR_7);
  }

  @Test
  void createCommand_passesCashOverrideAndItsCommentToService() throws Exception {
    var cash = new CashOverride(new BigDecimal("40000"), "Gateway balance at 10:15");
    given(
            commandRunner.createAndProcess(
                new CreateTransactionCommandRequest(
                    TUK75, REBALANCE, AS_OF_DATE, null, cash, null, null, null, null, null, null),
                SHARED_TOKEN_HOLDER))
        .willReturn(commandResponse());

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": 40000, "comment": "Gateway balance at 10:15"}}
                    """))
        .andExpect(status().isOk());

    then(commandRunner)
        .should()
        .createAndProcess(
            new CreateTransactionCommandRequest(
                TUK75, REBALANCE, AS_OF_DATE, null, cash, null, null, null, null, null, null),
            SHARED_TOKEN_HOLDER);
  }

  @Test
  void createCommand_passesTheExcludedInstrumentsToService() throws Exception {
    var request =
        new CreateTransactionCommandRequest(
            TUK75,
            REBALANCE,
            AS_OF_DATE,
            null,
            null,
            Set.of("IE00BFG1TM61", "IE00BMDBMY19"),
            null,
            null,
            null,
            null,
            null);
    given(commandRunner.createAndProcess(request, SHARED_TOKEN_HOLDER))
        .willReturn(commandResponse());

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "excludeIsins": ["IE00BFG1TM61", "IE00BMDBMY19"]}
                    """))
        .andExpect(status().isOk());

    then(commandRunner).should().createAndProcess(request, SHARED_TOKEN_HOLDER);
  }

  @Test
  void createCommand_passesTheVenueOverridesToService() throws Exception {
    var request =
        new CreateTransactionCommandRequest(
            TUK75,
            REBALANCE,
            AS_OF_DATE,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(new VenueOverride("IE00BMDBMY19", SEB)));
    given(commandRunner.createAndProcess(request, SHARED_TOKEN_HOLDER))
        .willReturn(commandResponse());

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "venueOverrides": [{"isin": "IE00BMDBMY19", "venue": "SEB"}]}
                    """))
        .andExpect(status().isOk());

    then(commandRunner).should().createAndProcess(request, SHARED_TOKEN_HOLDER);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[{\"isin\": \"IE00BMDBMY19\"}]",
        "[{\"isin\": \"ie00bmdbmy19\", \"venue\": \"SEB\"}]",
        "[{\"isin\": \"IE00BMDBMY19\", \"venue\": \"LHV\"}]",
        "[null]"
      })
  void createCommand_anIncompleteOrUnknownVenueOverride_isRejectedBeforeTheService(
      String venueOverrides) throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "venueOverrides": %s}
                    """
                        .formatted(venueOverrides)))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_anAcceptedDifferenceWithoutAnIsin_isRejectedByValidation() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "acceptedHoldingDifferences": {"isins": [null], "comment": "Late fill"}}
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(
            result ->
                assertThat(result.getResolvedException())
                    .isInstanceOf(MethodArgumentNotValidException.class));

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_excludedInstrumentThatIsNotAnIsin_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "excludeIsins": ["ie00bfg1tm61 "]}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_blankExcludedInstrument_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "excludeIsins": [" "]}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_cashWithoutComment_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": 40000, "comment": "  "}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_cashAsABareNumber_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10", "cash": 40000}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_cashAmountWithMoreThanCentPrecision_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": 40000.125, "comment": "Gateway balance at 10:15"}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_cashAmountWiderThanTheCashColumn_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": 100000000000000000, "comment": "Gateway balance at 10:15"}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommands_nullCashForAFund_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"funds": ["TUK75"], "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"TUK75": null}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_cashCommentOverFiveHundredCharacters_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": 40000, "comment": "%s"}}
                    """
                        .formatted("x".repeat(501))))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommands_passesEachFundsCashOverrideAndCommentToService() throws Exception {
    var cash = Map.of(TUK75, new CashOverride(new BigDecimal("40000"), "Gateway balance at 10:15"));
    given(
            commandRunner.createAndProcessAll(
                List.of(TUK75), REBALANCE, AS_OF_DATE, SHARED_TOKEN_HOLDER, cash))
        .willReturn(List.of(commandResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"funds": ["TUK75"], "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"TUK75": {"amount": 40000, "comment": "Gateway balance at 10:15"}}}
                    """))
        .andExpect(status().isOk());

    then(commandRunner)
        .should()
        .createAndProcessAll(List.of(TUK75), REBALANCE, AS_OF_DATE, SHARED_TOKEN_HOLDER, cash);
  }

  @Test
  void createCommands_cashWithoutCommentInMap_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"funds": ["TUK75"], "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"TUK75": {"amount": 40000}}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_negativeCash_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": -1, "comment": "Gateway balance at 10:15"}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommands_negativeCashInMap_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"funds": ["TUK75"], "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"TUK75": {"amount": -1, "comment": "Gateway balance at 10:15"}}}
                    """))
        .andExpect(status().isBadRequest());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void createCommand_withTokenDifferingInLastCharacter_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-tokeX")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void createCommand_withMissingFund_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void createCommandBatch_processesRequestedFunds() throws Exception {
    given(
            commandRunner.createAndProcessAll(
                List.of(TUK75, TUK00), REBALANCE, AS_OF_DATE, SHARED_TOKEN_HOLDER, Map.of()))
        .willReturn(
            List.of(
                commandResponse(),
                new TransactionCommandResponse(
                    2L,
                    TUK00,
                    REBALANCE,
                    AS_OF_DATE,
                    CALCULATED,
                    null,
                    List.of(),
                    11L,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    null,
                    PriceDateRule.FRESHEST_PER_INSTRUMENT,
                    List.of(),
                    List.of(),
                    List.of(),
                    null,
                    null)));

    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"funds": ["TUK75", "TUK00"], "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].fund").value("TUK75"))
        .andExpect(jsonPath("$[1].fund").value("TUK00"));
  }

  @Test
  void createCommandBatch_withoutFunds_processesAllFunds() throws Exception {
    given(
            commandRunner.createAndProcessAll(
                null, REBALANCE, AS_OF_DATE, SHARED_TOKEN_HOLDER, Map.of()))
        .willReturn(List.of(commandResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].fund").value("TUK75"));
  }

  @Test
  void createCommandBatch_withoutAMode_leavesEachFundToItsSuggestedMode() throws Exception {
    given(commandRunner.createAndProcessAll(null, null, AS_OF_DATE, SHARED_TOKEN_HOLDER, Map.of()))
        .willReturn(List.of(commandResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].fund").value("TUK75"));
  }

  @Test
  void getCommand_returnsCommandWithCalculationOutcome() throws Exception {
    given(adminService.getCommand(1L)).willReturn(Optional.of(commandResponse()));

    mockMvc
        .perform(get("/admin/transaction-commands/1").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(1))
        .andExpect(jsonPath("$.orders[0].orderUuid").value(ORDER_UUID.toString()))
        .andExpect(jsonPath("$.orders[0].comment").value("operator note"));
  }

  @Test
  void getCommand_unknownId_returnsNotFound() throws Exception {
    given(adminService.getCommand(999L)).willReturn(Optional.empty());

    mockMvc
        .perform(get("/admin/transaction-commands/999").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isNotFound());
  }

  @Test
  void getBatch_returnsBatchWithOrdersAndExportReferences() throws Exception {
    given(adminService.getBatch(10L)).willReturn(Optional.of(batchResponse()));

    mockMvc
        .perform(get("/admin/transaction-batches/10").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(10))
        .andExpect(jsonPath("$.status").value("SENT"))
        .andExpect(jsonPath("$.availableExports[0]").value("sebEtfXlsx"))
        .andExpect(
            jsonPath("$.driveFileUrls.sebEtfXlsx").value("https://drive.google.com/file/d/abc"))
        .andExpect(jsonPath("$.orders[0].instrumentIsin").value("IE00BFG1TM61"))
        .andExpect(jsonPath("$.calculationSnapshot.summary.tradeCount").value(1));
  }

  @Test
  void getBatch_unknownId_returnsNotFound() throws Exception {
    given(adminService.getBatch(999L)).willReturn(Optional.empty());

    mockMvc
        .perform(get("/admin/transaction-batches/999").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isNotFound());
  }

  @Test
  void giveFirstConfirmation_passesTheOperatorToTheServiceAndReturnsTheBatch() throws Exception {
    given(adminService.giveFirstConfirmation(10L, 3L, "operator-7")).willReturn(batchResponse());

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/first-confirmation")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content("{\"version\": 3}")
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(10));
  }

  private static final String THE_DAYS_TWO_BATCHES =
      """
      {"batches": [{"id": 10, "version": 3}, {"id": 11, "version": 5}]}
      """;

  @Test
  void sendBatches_sendsTheDaysBatchesTogetherInTheOperatorsNameAndReturnsThem() throws Exception {
    given(
            adminService.confirmAndSend(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)), "operator-7"))
        .willReturn(List.of(batchResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES)
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(10))
        .andExpect(jsonPath("$[0].status").value("SENT"))
        .andExpect(jsonPath("$[0].version").value(3));
  }

  private static final DashboardConfirmations THE_DASHBOARDS_TWO_CONFIRMATIONS =
      new DashboardConfirmations(
          "package-17",
          3L,
          new DashboardConfirmations.Confirmation(
              "staff2@tuleva.ee", "Portfolio Manager", Instant.parse("2026-06-10T08:44:00Z")),
          new DashboardConfirmations.Confirmation(
              "operator@tuleva.ee", "Test Operator", Instant.parse("2026-06-10T08:58:00Z")));

  private static final String THE_DASHBOARDS_CONFIRMATIONS_JSON =
      """
      "confirmations": {"packageId": "package-17", "packageVersion": 3,
        "first": {"email": "staff2@tuleva.ee", "name": "Portfolio Manager",
                  "at": "2026-06-10T08:44:00Z"},
        "second": {"email": "operator@tuleva.ee", "name": "Test Operator",
                   "at": "2026-06-10T08:58:00Z"}}
      """;

  private static String aDashboardSend(String moreFields) {
    return """
        {"batches": [{"id": 10, "version": 3}, {"id": 11, "version": 5}],
         "confirmedFingerprint": "%s",
         %s%s}
        """
        .formatted(A_FINGERPRINT, THE_DASHBOARDS_CONFIRMATIONS_JSON, moreFields);
  }

  @Test
  void sendBatches_aSendTheDashboardSigned_goesOutFromTheStatedPersonOnTheDashboardsConfirmations()
      throws Exception {
    given(
            adminService.sendConfirmedOnTheDashboard(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)),
                new DashboardSend(
                    new StatementOperator("operator@tuleva.ee", "Test Operator", "statement-1"),
                    A_FINGERPRINT,
                    2,
                    Map.of(OrderEmail.FT, "The sender's own FT text"),
                    THE_DASHBOARDS_TWO_CONFIRMATIONS)))
        .willReturn(List.of(batchResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(
                    aDashboardSend(
                        """
                        , "packageNumber": 2,
                        "emailTexts": {"FT": "The sender's own FT text"}"""))
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(10));
  }

  @Test
  void sendBatches_aSendTheDashboardSignedWithoutAPackageNumber_isTheDaysFirstPackage()
      throws Exception {
    given(
            adminService.sendConfirmedOnTheDashboard(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)),
                new DashboardSend(
                    new StatementOperator("operator@tuleva.ee", "Test Operator", "statement-1"),
                    A_FINGERPRINT,
                    1,
                    Map.of(),
                    THE_DASHBOARDS_TWO_CONFIRMATIONS)))
        .willReturn(List.of(batchResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(aDashboardSend("")))
        .andExpect(status().isOk());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"batches\": [{\"id\": 10, \"version\": 3}], \"confirmations\": {\"packageId\": \"p\","
            + " \"packageVersion\": 3, \"first\": {\"email\": \"staff2@tuleva.ee\", \"name\": \"A\","
            + " \"at\": \"2026-06-10T08:44:00Z\"}, \"second\": {\"email\": \"operator@tuleva.ee\","
            + " \"name\": \"B\", \"at\": \"2026-06-10T08:58:00Z\"}}}",
        "{\"batches\": [{\"id\": 10, \"version\": 3}], \"confirmedFingerprint\":"
            + " \"abababababababababababababababababababababababababababababababab\"}"
      })
  void sendBatches_aSendTheDashboardSignedWithoutItsFingerprintOrConfirmations_isRejected(
      String body) throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        ", \"packageNumber\": 0",
        ", \"emailTexts\": {\"NOT_AN_EMAIL\": \"x\"}",
        ", \"emailTexts\": {\"FT\": \" \"}"
      })
  void sendBatches_aSendTheDashboardSignedWithABadPackageNumberOrEmailText_isRejected(
      String moreFields) throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(aDashboardSend(moreFields)))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void sendBatches_aSendTheDashboardSignedByAnotherThanTheSecondConfirmer_isForbidden()
      throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("staff3@tuleva.ee", "Someone Else", "statement-1"))
                .contentType(APPLICATION_JSON)
                .content(aDashboardSend("")))
        .andExpect(status().isForbidden());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void sendBatches_aSendTheDashboardSignedWhoseTwoConfirmationsAreOnePersons_isForbidden()
      throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("staff2@tuleva.ee", "Portfolio Manager", "statement-1"))
                .contentType(APPLICATION_JSON)
                .content(
                    aDashboardSend("")
                        .replace(
                            "\"second\": {\"email\": \"operator@tuleva.ee\"",
                            "\"second\": {\"email\": \"STAFF2@tuleva.ee\"")))
        .andExpect(status().isForbidden());

    then(adminService).shouldHaveNoInteractions();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        ", \"packageNumber\": 2",
        ", \"emailTexts\": {\"FT\": \"text\"}",
        ", "
            + "\"confirmations\": {\"packageId\": \"p\", \"packageVersion\": 3,"
            + " \"first\": {\"email\": \"staff2@tuleva.ee\", \"name\": \"A\","
            + " \"at\": \"2026-06-10T08:44:00Z\"}, \"second\": {\"email\": \"staff1@tuleva.ee\","
            + " \"name\": \"B\", \"at\": \"2026-06-10T08:58:00Z\"}}"
      })
  void sendBatches_aTokenSendCarryingWhatOnlyTheDashboardSends_isRejected(String moreFields)
      throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"batches": [{"id": 10, "version": 3}]%s}
                    """
                        .formatted(moreFields))
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void sendBatches_withNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES))
        .andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"batches\": []}",
        "{\"batches\": [{\"id\": 10}]}",
        "{\"batches\": [{\"version\": 3}]}",
        "{\"batches\": [null]}"
      })
  void sendBatches_withoutEveryBatchAndItsReviewedVersion_isRejectedBeforeTheService(String body)
      throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(body)
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void sendBatches_aBatchNotAwaitingConfirmation_returnsConflict() throws Exception {
    given(adminService.confirmAndSend(any(), any()))
        .willThrow(
            new ResponseStatusException(
                CONFLICT, "Batch not awaiting confirmation: id=10, status=SENT"));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES)
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isConflict());
  }

  @Test
  void sendBatches_aBatchPreparedOnAnEarlierDay_returnsConflict() throws Exception {
    given(adminService.confirmAndSend(any(), any()))
        .willThrow(new TransactionBatchRefusedException("prepared on an earlier day"));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES)
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isConflict());
  }

  private static final String A_FINGERPRINT = "ab".repeat(32);

  @Test
  void sendBatches_withAConfirmedFingerprint_sendsOnlyAgainstThatFingerprint() throws Exception {
    given(
            adminService.confirmAndSend(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)),
                new DayFilesFingerprint(A_FINGERPRINT),
                "operator-7"))
        .willReturn(List.of(batchResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(theDaysTwoBatchesConfirmedAs(A_FINGERPRINT))
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(10));
  }

  @Test
  void sendBatches_filesChangedSinceTheConfirmedFingerprint_returnsConflict() throws Exception {
    given(adminService.confirmAndSend(any(), any(DayFilesFingerprint.class), any()))
        .willThrow(new TransactionBatchRefusedException("the day's files changed"));

    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(theDaysTwoBatchesConfirmedAs(A_FINGERPRINT))
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isConflict());
  }

  @Test
  void sendBatches_aConfirmedFingerprintThatIsNotASha256_isRejectedBeforeTheService()
      throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/send")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(theDaysTwoBatchesConfirmedAs("not-a-fingerprint"))
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void previewBatches_returnsTheDaysFilesAndTheirFingerprint() throws Exception {
    given(
            previewService.previewDay(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)),
                new TokenOperator("operator-7")))
        .willReturn(
            new DayFilesPreview(
                A_FINGERPRINT,
                List.of(
                    new DayFilesPreview.PreviewedFile(
                        "ftEtfXlsx",
                        "FT_ETF_orders_10062026.xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "AQI=")),
                List.of()));

    mockMvc
        .perform(
            post("/admin/transaction-batches/preview")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES)
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.fingerprint").value(A_FINGERPRINT))
        .andExpect(jsonPath("$.files[0].type").value("ftEtfXlsx"))
        .andExpect(jsonPath("$.files[0].fileName").value("FT_ETF_orders_10062026.xlsx"))
        .andExpect(
            jsonPath("$.files[0].mimeType")
                .value("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .andExpect(jsonPath("$.files[0].content").value("AQI="));
  }

  @Test
  void previewBatches_draftsEachEmailTheDaysFilesWouldBeSentIn_sayingWhatAVenueLacks()
      throws Exception {
    given(
            previewService.previewDay(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)),
                new TokenOperator("operator-7")))
        .willReturn(
            new DayFilesPreview(
                A_FINGERPRINT,
                List.of(),
                List.of(
                    new OrderEmailDraft(
                        OrderEmail.FT,
                        List.of("desk@ft.example"),
                        List.of("funds@tuleva.ee"),
                        "Tuleva ETF orders 10.06.2026 – MOC",
                        "FT_ETF_orders_10062026.xlsx",
                        "Hello,\n\nKind regards,\n",
                        List.of()),
                    new OrderEmailDraft(
                        OrderEmail.SEB_FUND,
                        List.of(),
                        List.of("funds@tuleva.ee"),
                        null,
                        "SEB_FUND_ORDERS_10062026.csv",
                        null,
                        List.of(
                            OrderEmailDraft.Problem.NO_RECIPIENTS,
                            OrderEmailDraft.Problem.NO_SUBJECT,
                            OrderEmailDraft.Problem.NO_TEXT)))));

    mockMvc
        .perform(
            post("/admin/transaction-batches/preview")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES)
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"fingerprint": "%s",
                     "files": [],
                     "emails": [
                       {"kind": "FT",
                        "to": ["desk@ft.example"],
                        "cc": ["funds@tuleva.ee"],
                        "subject": "Tuleva ETF orders 10.06.2026 – MOC",
                        "attachmentFileName": "FT_ETF_orders_10062026.xlsx",
                        "text": "Hello,\\n\\nKind regards,\\n",
                        "problems": []},
                       {"kind": "SEB_FUND",
                        "to": [],
                        "cc": ["funds@tuleva.ee"],
                        "subject": null,
                        "attachmentFileName": "SEB_FUND_ORDERS_10062026.csv",
                        "text": null,
                        "problems": ["NO_RECIPIENTS", "NO_SUBJECT", "NO_TEXT"]}]}
                    """
                        .formatted(A_FINGERPRINT),
                    JsonCompareMode.STRICT));
  }

  @Test
  void previewBatches_givesTheOperatorTheDashboardStatedTheDaysFiles() throws Exception {
    given(
            previewService.previewDay(
                List.of(new ReviewedBatch(10L, 3L), new ReviewedBatch(11L, 5L)),
                new StatementOperator("operator@tuleva.ee", "Test Operator", "statement-1")))
        .willReturn(new DayFilesPreview(A_FINGERPRINT, List.of(), List.of()));

    mockMvc
        .perform(
            post("/admin/transaction-batches/preview")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.fingerprint").value(A_FINGERPRINT));
  }

  @Test
  void previewBatches_withNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/preview")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(THE_DAYS_TWO_BATCHES))
        .andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  private static String theDaysTwoBatchesConfirmedAs(String fingerprint) {
    return """
        {"batches": [{"id": 10, "version": 3}, {"id": 11, "version": 5}],
         "confirmedFingerprint": "%s"}
        """
        .formatted(fingerprint);
  }

  @Test
  void cancelBatch_withReasonAndActor_invokesServiceAndReturnsBatch() throws Exception {
    given(adminService.cancelBatch(10L, "duplicate batch", "operator-7"))
        .willReturn(batchResponse());

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/cancel")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "duplicate batch"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(10));

    then(adminService).should().cancelBatch(10L, "duplicate batch", "operator-7");
  }

  @Test
  void cancelBatch_withoutActor_defaultsToAdmin() throws Exception {
    given(adminService.cancelBatch(10L, "duplicate batch", "shared-admin-token"))
        .willReturn(batchResponse());

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/cancel")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "duplicate batch"}
                    """))
        .andExpect(status().isOk());

    then(adminService).should().cancelBatch(10L, "duplicate batch", "shared-admin-token");
  }

  @Test
  void cancelBatch_blankReason_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/cancel")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "  "}
                    """))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void cancelBatch_invalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/cancel")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "duplicate batch"}
                    """))
        .andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void discardBatch_draftBatch_invokesServiceAndReturnsBatch() throws Exception {
    given(adminService.discardBatch(10L, "operator-7")).willReturn(batchResponse());

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/discard")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(10));

    then(adminService).should().discardBatch(10L, "operator-7");
  }

  @Test
  void discardBatch_withoutActor_defaultsToAdmin() throws Exception {
    given(adminService.discardBatch(10L, "shared-admin-token")).willReturn(batchResponse());

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/discard")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk());

    then(adminService).should().discardBatch(10L, "shared-admin-token");
  }

  @Test
  void discardBatch_nonDraftBatch_returnsConflict() throws Exception {
    given(adminService.discardBatch(10L, "shared-admin-token"))
        .willThrow(
            new ResponseStatusException(CONFLICT, "Batch not in DRAFT status: id=10, status=SENT"));

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/discard")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isConflict());
  }

  @Test
  void discardBatch_invalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-batches/10/discard")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void cancelOrder_withReasonAndActor_invokesServiceAndReturnsOrder() throws Exception {
    given(adminService.cancelOrder(100L, "trader error", "operator-7")).willReturn(orderResponse());

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/cancel")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "trader error"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(100));

    then(adminService).should().cancelOrder(100L, "trader error", "operator-7");
  }

  @Test
  void cancelOrder_withoutActor_defaultsToAdmin() throws Exception {
    given(adminService.cancelOrder(100L, "trader error", "shared-admin-token"))
        .willReturn(orderResponse());

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/cancel")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "trader error"}
                    """))
        .andExpect(status().isOk());

    then(adminService).should().cancelOrder(100L, "trader error", "shared-admin-token");
  }

  @Test
  void setOrderType_validType_invokesServiceAndReturnsOrder() throws Exception {
    given(adminService.setOrderType(100L, OrderType.NAV, "operator-7"))
        .willReturn(orderResponse(OrderType.NAV));

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/order-type")
                .with(csrf())
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"orderType": "NAV"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(100))
        .andExpect(jsonPath("$.orderType").value("NAV"));

    then(adminService).should().setOrderType(100L, OrderType.NAV, "operator-7");
  }

  @Test
  void setOrderType_withoutActor_defaultsToAdmin() throws Exception {
    given(adminService.setOrderType(100L, OrderType.RISK, "shared-admin-token"))
        .willReturn(orderResponse(OrderType.RISK));

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/order-type")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"orderType": "RISK"}
                    """))
        .andExpect(status().isOk());

    then(adminService).should().setOrderType(100L, OrderType.RISK, "shared-admin-token");
  }

  @Test
  void setOrderType_unknownType_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-orders/100/order-type")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"orderType": "VWAP"}
                    """))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void setOrderType_missingType_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-orders/100/order-type")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void setOrderType_notDraftOrder_returnsConflict() throws Exception {
    given(adminService.setOrderType(100L, OrderType.NAV, "shared-admin-token"))
        .willThrow(
            new ResponseStatusException(CONFLICT, "Only DRAFT orders can change order type"));

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/order-type")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"orderType": "NAV"}
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void cancelOrder_blankReason_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-orders/100/cancel")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "  "}
                    """))
        .andExpect(status().isBadRequest());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void cancelOrder_notSentOrder_returnsConflict() throws Exception {
    given(adminService.cancelOrder(100L, "trader error", "shared-admin-token"))
        .willThrow(
            new ResponseStatusException(
                CONFLICT, "Only SENT orders can be cancelled: id=100, status=DRAFT"));

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/cancel")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "trader error"}
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void cancelOrder_invalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-orders/100/cancel")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"reason": "trader error"}
                    """))
        .andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void downloadExport_returnsXlsxFile() throws Exception {
    byte[] xlsx = {1, 2, 3};
    given(adminService.exportFile(10L, "sebEtfXlsx")).willReturn(Optional.of(xlsx));

    mockMvc
        .perform(
            get("/admin/transaction-batches/10/exports/sebEtfXlsx")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string("Content-Disposition", "attachment; filename=\"batch-10-sebEtfXlsx.xlsx\""))
        .andExpect(content().bytes(xlsx));
  }

  @Test
  void downloadExport_missingExport_returnsNotFound() throws Exception {
    given(adminService.exportFile(10L, "sebEtfXlsx")).willReturn(Optional.empty());

    mockMvc
        .perform(
            get("/admin/transaction-batches/10/exports/sebEtfXlsx")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isNotFound());
  }

  @Test
  void downloadExport_sebFundOrderFile_isServedAsCsv() throws Exception {
    var csv = "Original reference;Client name\n".getBytes(UTF_8);
    given(adminService.exportFile(10L, "sebFundXlsx")).willReturn(Optional.of(csv));

    mockMvc
        .perform(
            get("/admin/transaction-batches/10/exports/sebFundXlsx")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/csv"))
        .andExpect(
            header()
                .string("Content-Disposition", "attachment; filename=\"batch-10-sebFundXlsx.csv\""))
        .andExpect(content().bytes(csv));
  }

  @Test
  void downloadExport_unknownExportType_returnsNotFound() throws Exception {
    mockMvc
        .perform(
            get("/admin/transaction-batches/10/exports/notAnExport")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isNotFound());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void createCommand_runsTheCalculationAsThePersonTheDashboardStated() throws Exception {
    given(commandRunner.createAndProcess(any(), eq(THE_STATED_OPERATOR)))
        .willReturn(commandResponse());

    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10",
                     "cash": {"amount": 40000, "comment": "Gateway balance at 10:15"},
                     "excludeIsins": ["IE00BFG1TM61"],
                     "manualAdjustments": {"IE00BMDBMY19": "1000.00"}}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(1));

    then(commandRunner).should().createAndProcess(any(), eq(THE_STATED_OPERATOR));
  }

  @Test
  void createCommand_withNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .with(csrf())
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isUnauthorized());

    then(commandRunner).shouldHaveNoInteractions();
  }

  @Test
  void createCommands_runsTheFundsCalculationsAsThePersonTheDashboardStated() throws Exception {
    given(
            commandRunner.createAndProcessAll(
                List.of(TUK75, TUK00), REBALANCE, AS_OF_DATE, THE_STATED_OPERATOR, Map.of()))
        .willReturn(List.of(commandResponse()));

    mockMvc
        .perform(
            post("/admin/transaction-commands/batch")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"funds": ["TUK75", "TUK00"], "mode": "REBALANCE", "asOfDate": "2026-06-10"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(1));
  }

  @Test
  void getBatch_isReadableByThePersonTheDashboardStated() throws Exception {
    given(adminService.getBatch(10L)).willReturn(Optional.of(batchResponse()));

    mockMvc
        .perform(
            get("/admin/transaction-batches/10")
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(10));
  }

  @Test
  void getBatch_withNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc.perform(get("/admin/transaction-batches/10")).andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void downloadExport_isServedToThePersonTheDashboardStated() throws Exception {
    byte[] xlsx = {1, 2, 3};
    given(adminService.exportFile(10L, "sebEtfXlsx")).willReturn(Optional.of(xlsx));

    mockMvc
        .perform(
            get("/admin/transaction-batches/10/exports/sebEtfXlsx")
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON))
        .andExpect(status().isOk())
        .andExpect(content().bytes(xlsx));
  }

  @Test
  void discardBatch_recordsThePersonTheDashboardStatedByTheirEmail() throws Exception {
    given(adminService.discardBatch(10L, "operator@tuleva.ee")).willReturn(batchResponse());

    mockMvc
        .perform(
            post("/admin/transaction-batches/10/discard")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON))
        .andExpect(status().isOk());

    then(adminService).should().discardBatch(10L, "operator@tuleva.ee");
  }

  @Test
  void discardBatch_withNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc
        .perform(post("/admin/transaction-batches/10/discard").with(csrf()))
        .andExpect(status().isUnauthorized());

    then(adminService).shouldHaveNoInteractions();
  }

  @Test
  void setOrderType_recordsThePersonTheDashboardStatedByTheirEmail() throws Exception {
    given(adminService.setOrderType(100L, OrderType.NAV, "operator@tuleva.ee"))
        .willReturn(orderResponse(OrderType.NAV));

    mockMvc
        .perform(
            post("/admin/transaction-orders/100/order-type")
                .with(csrf())
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"orderType": "NAV"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.orderType").value("NAV"));

    then(adminService).should().setOrderType(100L, OrderType.NAV, "operator@tuleva.ee");
  }
}
