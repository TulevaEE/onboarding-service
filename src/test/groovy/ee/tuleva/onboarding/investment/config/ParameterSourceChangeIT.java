package ee.tuleva.onboarding.investment.config;

import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@DataJpaTest
@Import({
  InvestmentParameterRepository.class,
  ParameterChangeController.class,
  ParameterSourceController.class,
  ParameterChanges.class,
  ParameterChangeStore.class,
  ParameterSources.class,
  ParameterSourceStore.class,
  ParameterSourceChangeIT.FixedClock.class
})
class ParameterSourceChangeIT {

  private static final Instant NOW = Instant.parse("2026-12-04T22:30:00Z");
  private static final String PARAMETER = "NAV_FLOW_CONSISTENCY_THRESHOLD";
  private static final String CASH_BUFFER_PARAMETER = "CASH_BUFFER_OUTFLOW_PERCENTILE";
  private static final String PROPOSER = "proposer@tuleva.ee";
  private static final String FIRST_APPROVER = "approver1@tuleva.ee";
  private static final String SECOND_APPROVER = "approver2@tuleva.ee";

  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @Autowired ParameterChangeController controller;
  @Autowired ParameterSourceController sourceController;
  @Autowired JdbcClient jdbcClient;

  MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.standaloneSetup(controller, sourceController).build();
  }

  @Test
  void anUnknownSourceIsSetOnOneOtherPersonsApprovalAndKeptWithWhoSetItAndWhen() throws Exception {
    setSource(PARAMETER, "PORTFOLIO_MANAGER_DECISION", "proposal-1", "statement-1", SECOND_APPROVER)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.parameter").value(PARAMETER))
        .andExpect(jsonPath("$.previousSourceType").value("UNKNOWN"))
        .andExpect(jsonPath("$.sourceType").value("PORTFOLIO_MANAGER_DECISION"))
        .andExpect(jsonPath("$.document").value("Decision of 2026-12-01"))
        .andExpect(jsonPath("$.point").value("p 1"))
        .andExpect(jsonPath("$.recordedAt").value("2026-12-04T22:30:00Z"));

    assertThat(currentSourceOf(PARAMETER))
        .isEqualTo(tuple("PORTFOLIO_MANAGER_DECISION", "Decision of 2026-12-01", "p 1"));
    assertThat(sourceChanges())
        .containsExactly(
            tuple(
                PARAMETER,
                "UNKNOWN",
                "PORTFOLIO_MANAGER_DECISION",
                "proposal-1",
                PROPOSER,
                SECOND_APPROVER,
                "statement-1",
                List.of(SECOND_APPROVER)));
  }

  @Test
  void aSetSourceDecidesHowManyApprovalsTheParametersChangesTake() throws Exception {
    setSource(PARAMETER, "PORTFOLIO_MANAGER_DECISION", "proposal-1", "statement-1", SECOND_APPROVER)
        .andExpect(status().isCreated());

    mockMvc
        .perform(
            post("/admin/investment-parameters/versions")
                .requestAttr(StatedOperator.ATTRIBUTE, statementOf(SECOND_APPROVER, "statement-2"))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"parameter": "%s", "effectiveDate": "2026-12-07", "value": 0.0375,
                     "evidence": {"proposalId": "change-1", "reason": "Fewer false alarms",
                      "changeSource": {"type": "DECISION", "reference": "Committee"},
                      "proposal": {"email": "%s", "name": "Proposer", "at": "2026-12-04T20:00:00Z"},
                      "approvals": [{"email": "%s", "name": "Approver",
                                     "at": "2026-12-04T21:00:00Z"}]}}"""
                        .formatted(PARAMETER, PROPOSER, SECOND_APPROVER)))
        .andExpect(status().isCreated());
  }

  @Test
  void aKnownSourceChangesOnlyWithTwoOtherPeoplesApprovalsAndTheLatestIsInForce() throws Exception {
    setSource(PARAMETER, "PORTFOLIO_MANAGER_DECISION", "proposal-1", "statement-1", SECOND_APPROVER)
        .andExpect(status().isCreated());

    setSource(PARAMETER, "OPERATIONAL_RULES", "proposal-2", "statement-2", SECOND_APPROVER)
        .andExpect(status().isForbidden());
    setSource(
            PARAMETER,
            "OPERATIONAL_RULES",
            "proposal-3",
            "statement-3",
            FIRST_APPROVER,
            SECOND_APPROVER)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.previousSourceType").value("PORTFOLIO_MANAGER_DECISION"));

    assertThat(currentSourceOf(PARAMETER))
        .isEqualTo(tuple("OPERATIONAL_RULES", "Decision of 2026-12-01", "p 1"));
    assertThat(sourceChanges())
        .extracting(row -> row.toList().get(2))
        .containsExactly("PORTFOLIO_MANAGER_DECISION", "OPERATIONAL_RULES");
  }

  @Test
  void everyCashBufferParameterComesFromTheSisekord() {
    var cashBufferParameters =
        Arrays.stream(InvestmentParameter.values())
            .map(Enum::name)
            .filter(name -> name.startsWith("CASH_BUFFER_"))
            .toList();

    assertThat(cashBufferParameters)
        .hasSize(6)
        .allSatisfy(
            parameter ->
                assertThat(currentSourceOf(parameter))
                    .isEqualTo(tuple("SISEKORD", "Sisekord 4", null)));
  }

  @Test
  void aCashBufferParameterIsNotChangedByItsProposerAlone() throws Exception {
    versionOf(CASH_BUFFER_PARAMETER).andExpect(status().isForbidden());

    assertThat(parameterChangeCount()).isZero();
  }

  @Test
  void aCashBufferParameterChangesOnOneOtherPersonsApproval() throws Exception {
    versionOf(CASH_BUFFER_PARAMETER, SECOND_APPROVER).andExpect(status().isCreated());

    assertThat(parameterChangeCount()).isOne();
  }

  @Test
  void aCashBufferParametersSourceIsNotRenamedOnOneOtherPersonsApproval() throws Exception {
    setSource(
            CASH_BUFFER_PARAMETER,
            "PORTFOLIO_MANAGER_DECISION",
            "proposal-1",
            "statement-1",
            SECOND_APPROVER)
        .andExpect(status().isForbidden());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void aSourceIsNeverSetBackToUnknown() throws Exception {
    setSource(PARAMETER, "UNKNOWN", "proposal-1", "statement-1", FIRST_APPROVER, SECOND_APPROVER)
        .andExpect(status().isBadRequest());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void aSourceWithoutItsDocumentIsRefused() throws Exception {
    send(
            """
            {"parameter": "%s", "source": {"type": "SISEKORD", "document": " "},
             "evidence": %s}"""
                .formatted(PARAMETER, evidence("proposal-1", SECOND_APPROVER)),
            "statement-1")
        .andExpect(status().isBadRequest());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void aSourceWithoutAPointIsKeptWithoutOne() throws Exception {
    send(
            """
            {"parameter": "%s", "source": {"type": "FUND_TERMS", "document": "Fund terms"},
             "evidence": %s}"""
                .formatted(PARAMETER, evidence("proposal-1", SECOND_APPROVER)),
            "statement-1")
        .andExpect(status().isCreated());

    assertThat(currentSourceOf(PARAMETER)).isEqualTo(tuple("FUND_TERMS", "Fund terms", null));
  }

  @Test
  void theUnitReconciliationThresholdsGetTheirSourceToo() throws Exception {
    setSource(
            "UNIT_RECONCILIATION_THRESHOLD",
            "OPERATIONAL_RULES",
            "proposal-1",
            "statement-1",
            SECOND_APPROVER)
        .andExpect(status().isCreated());

    assertThat(currentSourceOf("UNIT_RECONCILIATION_THRESHOLD"))
        .isEqualTo(tuple("OPERATIONAL_RULES", "Decision of 2026-12-01", "p 1"));
  }

  @Test
  void aParameterNoCheckReadsGetsNoSource() throws Exception {
    setSource(
            "FUND_VALUE_INTEGRITY_DEUTSCHE_BOERSE_ROUNDING_ALLOWANCE",
            "OPERATIONAL_RULES",
            "proposal-1",
            "statement-1",
            SECOND_APPROVER)
        .andExpect(status().isBadRequest());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void anUnknownSourceIsNotNamedByItsProposerAlone() throws Exception {
    send(
            """
            {"parameter": "%s", "source": %s, "evidence": %s}"""
                .formatted(PARAMETER, source("OPERATIONAL_RULES"), evidence("proposal-1")),
            statementOf(PROPOSER, "statement-1"))
        .andExpect(status().isBadRequest());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void theProposerCannotApproveTheSourceTheyProposed() throws Exception {
    setSource(PARAMETER, "OPERATIONAL_RULES", "proposal-1", "statement-1", PROPOSER)
        .andExpect(status().isForbidden());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void theStatementMustComeFromTheLastApprover() throws Exception {
    send(
            """
            {"parameter": "%s", "source": %s, "evidence": %s}"""
                .formatted(
                    PARAMETER,
                    source("OPERATIONAL_RULES"),
                    evidence("proposal-1", SECOND_APPROVER)),
            statementOf(FIRST_APPROVER, "statement-1"))
        .andExpect(status().isForbidden());

    assertThat(sourceChanges()).isEmpty();
  }

  @Test
  void aProposalAppliedOnceIsNotAppliedAgain() throws Exception {
    setSource(PARAMETER, "OPERATIONAL_RULES", "proposal-1", "statement-1", SECOND_APPROVER)
        .andExpect(status().isCreated());

    setSource(
            PARAMETER,
            "OPERATIONAL_RULES",
            "proposal-1",
            "statement-2",
            FIRST_APPROVER,
            SECOND_APPROVER)
        .andExpect(status().isConflict());

    assertThat(sourceChanges()).hasSize(1);
  }

  @Test
  void aSourceWithoutAnOperatorStatementIsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/investment-parameters/sources")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"parameter": "%s", "source": %s, "evidence": %s}"""
                        .formatted(
                            PARAMETER,
                            source("OPERATIONAL_RULES"),
                            evidence("proposal-1", SECOND_APPROVER))))
        .andExpect(status().isUnauthorized());

    assertThat(sourceChanges()).isEmpty();
  }

  private ResultActions setSource(
      String parameter, String type, String proposalId, String statementId, String... approvers)
      throws Exception {
    return send(
        """
        {"parameter": "%s", "source": %s, "evidence": %s}"""
            .formatted(parameter, source(type), evidence(proposalId, approvers)),
        statementOf(approvers[approvers.length - 1], statementId));
  }

  private ResultActions versionOf(String parameter, String... approvers) throws Exception {
    var appliedBy = approvers.length == 0 ? PROPOSER : approvers[approvers.length - 1];
    return mockMvc.perform(
        post("/admin/investment-parameters/versions")
            .requestAttr(StatedOperator.ATTRIBUTE, statementOf(appliedBy, "statement-1"))
            .contentType(APPLICATION_JSON)
            .content(
                """
                {"parameter": "%s", "effectiveDate": "2026-12-07", "value": 0.9,
                 "evidence": {"proposalId": "change-1", "reason": "Yearly reserve review",
                  "changeSource": {"type": "DECISION", "reference": "Reserve review"},
                  "proposal": {"email": "%s", "name": "Proposer", "at": "2026-12-04T20:00:00Z"},
                  "approvals": [%s]}}"""
                    .formatted(parameter, PROPOSER, approvals(approvers))));
  }

  private ResultActions send(String body, String statementId) throws Exception {
    return send(body, statementOf(SECOND_APPROVER, statementId));
  }

  private ResultActions send(String body, StatedOperator operator) throws Exception {
    return mockMvc.perform(
        post("/admin/investment-parameters/sources")
            .requestAttr(StatedOperator.ATTRIBUTE, operator)
            .contentType(APPLICATION_JSON)
            .content(body));
  }

  private static StatedOperator statementOf(String email, String statementId) {
    return new StatedOperator(email, "Approver", statementId);
  }

  private static String source(String type) {
    return """
        {"type": "%s", "document": "Decision of 2026-12-01", "point": "p 1"}"""
        .formatted(type);
  }

  private static String evidence(String proposalId, String... approvers) {
    return """
        {"proposalId": "%s",
         "proposal": {"email": "%s", "name": "Proposer", "at": "2026-12-04T20:00:00Z"},
         "approvals": [%s]}"""
        .formatted(proposalId, PROPOSER, approvals(approvers));
  }

  private static String approvals(String... approvers) {
    return Arrays.stream(approvers)
        .map(
            approver ->
                """
                {"email": "%s", "name": "Approver", "at": "2026-12-04T21:00:00Z"}"""
                    .formatted(approver))
        .collect(Collectors.joining(", "));
  }

  private long parameterChangeCount() {
    return jdbcClient
        .sql("SELECT count(*) FROM investment_parameter_change")
        .query(Long.class)
        .single();
  }

  private Tuple currentSourceOf(String parameter) {
    return jdbcClient
        .sql(
            """
            SELECT source_type, source_document, source_point
            FROM v_investment_parameter_source
            WHERE parameter_name = :name
            """)
        .param("name", parameter)
        .query((rs, rowNum) -> tuple(rs.getString(1), rs.getString(2), rs.getString(3)))
        .single();
  }

  private List<Tuple> sourceChanges() {
    return jdbcClient
        .sql(
            """
            SELECT id, parameter_name, previous_source_type, source_type, dashboard_proposal_id,
                   proposed_by, requested_by, operator_statement_id
            FROM investment_parameter_source_change
            ORDER BY id
            """)
        .query(
            (rs, rowNum) ->
                tuple(
                    rs.getString(2),
                    rs.getString(3),
                    rs.getString(4),
                    rs.getString(5),
                    rs.getString(6),
                    rs.getString(7),
                    rs.getString(8),
                    approversOf(rs.getLong(1))))
        .list();
  }

  private List<String> approversOf(long sourceChangeId) {
    return jdbcClient
        .sql(
            """
            SELECT approved_by FROM investment_parameter_source_change_approval
            WHERE source_change_id = :id ORDER BY approval_number
            """)
        .param("id", sourceChangeId)
        .query(String.class)
        .list();
  }
}
