package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ESCALATION_LOOKBACK_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.NAV_FLOW_CONSISTENCY_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.SEB_FUND_CONFIRMATION_NAV_TOLERANCE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
  ParameterChanges.class,
  InstrumentTradingExceptions.class,
  ParameterChangeStore.class,
  ParameterSourceStore.class,
  ParameterChangeIT.FixedClock.class
})
class ParameterChangeIT {

  private static final Instant NOW = Instant.parse("2026-12-04T22:30:00Z");
  private static final LocalDate TALLINN_TODAY = LocalDate.parse("2026-12-05");
  private static final String ISIN = "ZZ0000000001";
  private static final String PROPOSER = "proposer@tuleva.ee";
  private static final String FIRST_APPROVER = "approver1@tuleva.ee";
  private static final String SECOND_APPROVER = "approver2@tuleva.ee";
  private static final StatedOperator SECOND_APPROVER_STATEMENT =
      new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-1");
  private static final StatedOperator PROPOSER_STATEMENT =
      new StatedOperator(PROPOSER, "Proposer", "statement-1");

  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @Autowired ParameterChangeController controller;
  @Autowired InvestmentParameterRepository parameters;
  @Autowired JdbcClient jdbcClient;
  @Autowired InstrumentTradingExceptions tradingExceptions;

  MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @Test
  void aVersionTwoPeopleApprovedIsInForceFromItsEffectiveDateWithItsEvidence() throws Exception {
    var before = parameters.findLatestValue(NAV_FLOW_CONSISTENCY_THRESHOLD, TALLINN_TODAY);

    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
             "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-1", FIRST_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.parameter").value("NAV_FLOW_CONSISTENCY_THRESHOLD"))
        .andExpect(jsonPath("$.change").value("VERSION"))
        .andExpect(jsonPath("$.effectiveDate").value("2026-12-07"))
        .andExpect(jsonPath("$.recordedAt").value("2026-12-04T22:30:00Z"));

    assertThat(
            parameters.findLatestValue(
                NAV_FLOW_CONSISTENCY_THRESHOLD, LocalDate.parse("2026-12-06")))
        .isEqualByComparingTo(before);
    assertThat(
            parameters.findLatestValue(
                NAV_FLOW_CONSISTENCY_THRESHOLD, LocalDate.parse("2026-12-07")))
        .isEqualByComparingTo("0.0375");
    assertThat(changes())
        .containsExactly(
            tuple(
                "NAV_FLOW_CONSISTENCY_THRESHOLD",
                null,
                null,
                LocalDate.parse("2026-12-07"),
                "VERSION",
                "Fewer false alarms",
                "DECISION",
                "Investment committee 2026-12-01",
                "proposal-1",
                PROPOSER,
                SECOND_APPROVER,
                "statement-1"));
    assertThat(approvals()).containsExactly(tuple(1, FIRST_APPROVER), tuple(2, SECOND_APPROVER));
  }

  @Test
  void aWithdrawnIsinValueGivesWayToTheGlobalValueFromItsEffectiveDate() throws Exception {
    insertIsinValue(SEB_FUND_CONFIRMATION_NAV_TOLERANCE, "0.009");
    var global =
        parameters.findLatestValue(
            SEB_FUND_CONFIRMATION_NAV_TOLERANCE, LocalDate.parse("2026-12-08"));

    change(
            "withdrawals",
            """
            {"parameter": "SEB_FUND_CONFIRMATION_NAV_TOLERANCE", "isin": "%s",
             "effectiveDate": "2026-12-08", "evidence": %s}"""
                .formatted(ISIN, evidence("proposal-2", FIRST_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.change").value("WITHDRAWAL"))
        .andExpect(jsonPath("$.isin").value(ISIN));

    assertThat(
            parameters.findLatestValueForIsinOrGlobal(
                SEB_FUND_CONFIRMATION_NAV_TOLERANCE, ISIN, LocalDate.parse("2026-12-07")))
        .isEqualByComparingTo("0.009");
    assertThat(
            parameters.findLatestValueForIsinOrGlobal(
                SEB_FUND_CONFIRMATION_NAV_TOLERANCE, ISIN, LocalDate.parse("2026-12-08")))
        .isEqualByComparingTo(global);
  }

  @Test
  void aUnitReconciliationThresholdVersionIsInForceFromItsEffectiveDate() throws Exception {
    change(
            "unit-reconciliation-thresholds/versions",
            """
            {"fund": "TKF100", "effectiveDate": "2026-12-05", "warningUnits": 1.5,
             "failUnits": 2.5, "evidence": %s}"""
                .formatted(evidence("proposal-3", FIRST_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.parameter").value("UNIT_RECONCILIATION_THRESHOLD"))
        .andExpect(jsonPath("$.fund").value("TKF100"));

    assertThat(unitThresholdsOf(TKF100.name()))
        .containsExactly(
            tuple(LocalDate.parse("2000-01-01"), "0.50000000", "0.50000000", false),
            tuple(TALLINN_TODAY, "1.50000000", "2.50000000", true));
  }

  @Test
  void aBackDatedChangeIsRefusedAndNothingIsWritten() throws Exception {
    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-04",
             "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-4", FIRST_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aNegativeValueIsRefused() throws Exception {
    versionOf("NAV_FLOW_CONSISTENCY_THRESHOLD", "-0.01").andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aFractionOfADayIsRefusedForAParameterCountedInDays() throws Exception {
    versionOf(ESCALATION_LOOKBACK_DAYS.name(), "2.5").andExpect(status().isBadRequest());
    versionOf(ESCALATION_LOOKBACK_DAYS.name(), "0").andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aValueBeyondTheStoredPrecisionIsRefused() throws Exception {
    versionOf("NAV_FLOW_CONSISTENCY_THRESHOLD", "0.00000000001").andExpect(status().isBadRequest());
    versionOf("NAV_FLOW_CONSISTENCY_THRESHOLD", "1000000000").andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void anUnknownParameterNameIsRefused() throws Exception {
    versionOf("NO_SUCH_PARAMETER", "0.01").andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aScopeThatHasNeverHadAValueIsRefused() throws Exception {
    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "fund": "TKF100",
             "effectiveDate": "2026-12-07", "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-5", FIRST_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aFailThresholdBelowTheWarningThresholdIsRefused() throws Exception {
    change(
            "unit-reconciliation-thresholds/versions",
            """
            {"fund": "TKF100", "effectiveDate": "2026-12-05", "warningUnits": 2,
             "failUnits": 1, "evidence": %s}"""
                .formatted(evidence("proposal-6", FIRST_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aParameterFromASisekordIsNotChangedByItsProposerAlone() throws Exception {
    change(
            "versions",
            """
            {"parameter": "ESCALATION_THRESHOLD_DAYS", "effectiveDate": "2026-12-07",
             "value": 5, "evidence": %s}"""
                .formatted(evidence("proposal-7")),
            PROPOSER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aParameterFromASisekordAppliesOnOneOtherPersonsApproval() throws Exception {
    change(
            "versions",
            """
            {"parameter": "ESCALATION_THRESHOLD_DAYS", "effectiveDate": "2026-12-07",
             "value": 5, "evidence": %s}"""
                .formatted(evidence("proposal-7", SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());

    assertThat(approvals()).containsExactly(tuple(1, SECOND_APPROVER));
  }

  @Test
  void aParameterFromASisekordIsNotChangedByItsProposerApprovingItUnderAnotherSpelling()
      throws Exception {
    change(
            "versions",
            """
            {"parameter": "ESCALATION_THRESHOLD_DAYS", "effectiveDate": "2026-12-07",
             "value": 5, "evidence": {"proposalId": "proposal-7", "reason": "Fewer false alarms",
              "changeSource": {"type": "DECISION", "reference": "Investment committee"},
              "proposal": {"email": "Proposer@Tuleva.ee", "name": "Proposer",
                           "at": "2026-12-04T20:00:00Z"},
              "approvals": [{"email": "%s", "name": "Proposer", "at": "2026-12-04T21:00:00Z"}]}}"""
                .formatted(PROPOSER),
            PROPOSER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aParameterOfUnknownSourceIsNotChangedByItsProposerAlone() throws Exception {
    versionProposedAlone("NAV_FLOW_CONSISTENCY_THRESHOLD", "proposal-8", PROPOSER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aParameterOfUnknownSourceAppliesOnOneOtherPersonsApproval() throws Exception {
    versionApprovedOnlyBy("NAV_FLOW_CONSISTENCY_THRESHOLD", "proposal-8")
        .andExpect(status().isCreated());

    assertThat(approvals()).containsExactly(tuple(1, SECOND_APPROVER));
  }

  @Test
  void aUnitReconciliationThresholdOfUnknownSourceIsNotChangedByItsProposerAlone()
      throws Exception {
    change(
            "unit-reconciliation-thresholds/versions",
            """
            {"fund": "TKF100", "effectiveDate": "2026-12-07", "warningUnits": 2,
             "failUnits": 20, "evidence": %s}"""
                .formatted(evidence("proposal-8")),
            PROPOSER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aParameterFromThePortfolioManagersDecisionAppliesOnItsProposalAlone() throws Exception {
    sourceIs(NAV_FLOW_CONSISTENCY_THRESHOLD, "PORTFOLIO_MANAGER_DECISION");

    versionProposedAlone("NAV_FLOW_CONSISTENCY_THRESHOLD", "proposal-9", PROPOSER_STATEMENT)
        .andExpect(status().isCreated());

    assertThat(changes())
        .containsExactly(
            tuple(
                "NAV_FLOW_CONSISTENCY_THRESHOLD",
                null,
                null,
                LocalDate.parse("2026-12-07"),
                "VERSION",
                "Fewer false alarms",
                "DECISION",
                "Investment committee 2026-12-01",
                "proposal-9",
                PROPOSER,
                PROPOSER,
                "statement-1"));
    assertThat(approvals()).isEmpty();
  }

  @Test
  void aParameterFromThePortfolioManagersDecisionAlsoAppliesWithAnotherPersonsApproval()
      throws Exception {
    sourceIs(NAV_FLOW_CONSISTENCY_THRESHOLD, "PORTFOLIO_MANAGER_DECISION");

    versionApprovedOnlyBy("NAV_FLOW_CONSISTENCY_THRESHOLD", "proposal-9")
        .andExpect(status().isCreated());

    assertThat(approvals()).containsExactly(tuple(1, SECOND_APPROVER));
  }

  @Test
  void aChangeNobodyElseApprovedIsAppliedOnlyUnderItsProposersStatement() throws Exception {
    sourceIs(NAV_FLOW_CONSISTENCY_THRESHOLD, "OPERATIONAL_RULES");

    versionProposedAlone("NAV_FLOW_CONSISTENCY_THRESHOLD", "proposal-9", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aChangeWithoutItsListOfApprovalsIsRefused() throws Exception {
    sourceIs(NAV_FLOW_CONSISTENCY_THRESHOLD, "PORTFOLIO_MANAGER_DECISION");

    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
             "value": 0.0375, "evidence": {"proposalId": "proposal-9",
              "reason": "Fewer false alarms",
              "changeSource": {"type": "DECISION", "reference": "Investment committee"},
              "proposal": {"email": "%s", "name": "Proposer", "at": "2026-12-04T20:00:00Z"}}}"""
                .formatted(PROPOSER),
            PROPOSER_STATEMENT)
        .andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
  }

  @Test
  void theStatementMustComeFromTheLastApprover() throws Exception {
    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
             "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-10", SECOND_APPROVER, FIRST_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void theProposerCannotApproveTheirOwnProposal() throws Exception {
    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
             "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-11", PROPOSER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void onePersonCannotGiveBothApprovals() throws Exception {
    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
             "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-12", SECOND_APPROVER, SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isForbidden());

    assertThat(changes()).isEmpty();
  }

  @Test
  void aProposalAppliedOnceIsNotAppliedAgain() throws Exception {
    versionOf("NAV_FLOW_CONSISTENCY_THRESHOLD", "0.0375").andExpect(status().isCreated());

    change(
            "versions",
            """
            {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
             "value": 0.0375, "evidence": %s}"""
                .formatted(evidence("proposal-0", FIRST_APPROVER, SECOND_APPROVER)),
            new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2"))
        .andExpect(status().isConflict());

    assertThat(changes()).hasSize(1);
  }

  @Test
  void aChangeWithoutAnOperatorStatementIsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/investment-parameters/versions")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"parameter": "NAV_FLOW_CONSISTENCY_THRESHOLD", "effectiveDate": "2026-12-07",
                     "value": 0.0375, "evidence": %s}"""
                        .formatted(evidence("proposal-13", FIRST_APPROVER, SECOND_APPROVER))))
        .andExpect(status().isUnauthorized());

    assertThat(changes()).isEmpty();
  }

  @Test
  void everyKnownParameterHasItsSourceStored() {
    var known =
        Arrays.stream(InvestmentParameter.values())
            .map(Enum::name)
            .collect(Collectors.toCollection(TreeSet::new));
    known.add("UNIT_RECONCILIATION_THRESHOLD");
    known.add("INSTRUMENT_TRADING_EXCEPTION");

    assertThat(
            jdbcClient
                .sql("SELECT parameter_name FROM investment_parameter_source")
                .query(String.class)
                .list())
        .containsExactlyInAnyOrderElementsOf(known);
  }

  @Test
  void anInstrumentTradingExceptionOneOtherPersonApprovedSetsTheVenueFromItsEffectiveDate()
      throws Exception {
    inTheInstrumentReference(ISIN, "ETF");

    tradingException(
            "proposal-ite-1", "\"orderVenue\": \"SEB\"", "2026-12-07", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.parameter").value("INSTRUMENT_TRADING_EXCEPTION"))
        .andExpect(jsonPath("$.isin").value(ISIN))
        .andExpect(jsonPath("$.effectiveDate").value("2026-12-07"));

    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-06"))).isEmpty();
    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-07")))
        .containsExactly(
            Map.entry(
                ISIN,
                new InstrumentTradingException(
                    ISIN,
                    LocalDate.parse("2026-12-07"),
                    "SEB",
                    null,
                    changeIdOf("proposal-ite-1"))));
  }

  @Test
  void aLaterInstrumentTradingExceptionKeepsTheSettingItDoesNotName() throws Exception {
    inTheInstrumentReference(ISIN, "ETF");
    tradingException(
            "proposal-ite-2", "\"orderVenue\": \"SEB\"", "2026-12-07", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());

    tradingException(
            "proposal-ite-3",
            "\"fastSell\": false",
            "2026-12-09",
            new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2"))
        .andExpect(status().isCreated());

    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-09")).get(ISIN))
        .extracting(InstrumentTradingException::orderVenue, InstrumentTradingException::fastSell)
        .containsExactly("SEB", false);
  }

  @Test
  void anInstrumentTradingExceptionDatedBeforeOneAlreadyRecordedIsRefusedAndTheLaterOneStands()
      throws Exception {
    inTheInstrumentReference(ISIN, "ETF");
    tradingException(
            "proposal-ite-10", "\"fastSell\": false", "2026-12-20", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());

    tradingException(
            "proposal-ite-11",
            "\"orderVenue\": \"SEB\"",
            "2026-12-10",
            new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2"))
        .andExpect(status().isConflict());

    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-15"))).isEmpty();
    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-20")).get(ISIN))
        .extracting(InstrumentTradingException::orderVenue, InstrumentTradingException::fastSell)
        .containsExactly(null, false);
  }

  @Test
  void anInstrumentTradingExceptionOnTheDateOfTheLatestOneKeepsWhatItDoesNotName()
      throws Exception {
    inTheInstrumentReference(ISIN, "ETF");
    tradingException(
            "proposal-ite-12", "\"fastSell\": false", "2026-12-20", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());

    tradingException(
            "proposal-ite-13",
            "\"orderVenue\": \"SEB\"",
            "2026-12-20",
            new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2"))
        .andExpect(status().isCreated());

    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-20")).get(ISIN))
        .extracting(InstrumentTradingException::orderVenue, InstrumentTradingException::fastSell)
        .containsExactly("SEB", false);
  }

  @Test
  void anInstrumentTradingExceptionThatNamesNothingOrCannotBeTradedAsNamedIsRefused()
      throws Exception {
    inTheInstrumentReference(ISIN, "FUND");
    inTheInstrumentReference("ZZ0000000002", "BOND");

    tradingException(
            "proposal-ite-4", "\"orderVenue\": null", "2026-12-07", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());
    tradingException(
            "proposal-ite-5", "\"orderVenue\": \"NASDAQ\"", "2026-12-07", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());
    tradingException(
            "proposal-ite-6", "\"orderVenue\": \"FT\"", "2026-12-07", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());
    tradingException(
            "proposal-ite-7", "\"fastSell\": true", "2026-12-04", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());
    change(
            "instrument-trading-exceptions/versions",
            """
            {"isin": "ZZ0000000002", "effectiveDate": "2026-12-07", "fastSell": true,
             "evidence": %s}"""
                .formatted(evidence("proposal-ite-8", SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());
    change(
            "instrument-trading-exceptions/versions",
            """
            {"isin": "ZZ0000000003", "effectiveDate": "2026-12-07", "fastSell": true,
             "evidence": %s}"""
                .formatted(evidence("proposal-ite-9", SECOND_APPROVER)),
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());

    assertThat(changes()).isEmpty();
    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2027-01-01"))).isEmpty();
  }

  @Test
  void aWithdrawnExceptionReturnsTheInstrumentToItsTypeDefaultFromTheWithdrawalsEffectiveDate()
      throws Exception {
    inTheInstrumentReference(ISIN, "ETF");
    tradingException(
            "proposal-ite-20",
            "\"orderVenue\": \"SEB\", \"fastSell\": false",
            "2026-12-07",
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());

    tradingExceptionWithdrawal(
            "proposal-ite-21",
            "[\"ORDER_VENUE\", \"FAST_SELL\"]",
            "2026-12-09",
            new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.parameter").value("INSTRUMENT_TRADING_EXCEPTION"))
        .andExpect(jsonPath("$.isin").value(ISIN))
        .andExpect(jsonPath("$.effectiveDate").value("2026-12-09"))
        .andExpect(jsonPath("$.change").value("WITHDRAWAL"));

    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-08")).get(ISIN))
        .extracting(InstrumentTradingException::orderVenue, InstrumentTradingException::fastSell)
        .containsExactly("SEB", false);
    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-09"))).isEmpty();
    assertThat(changeTypeOf("proposal-ite-21")).isEqualTo("WITHDRAWAL");
  }

  @Test
  void aWithdrawalOfOneSettingReturnsOnlyThatSettingToTheTypeDefault() throws Exception {
    inTheInstrumentReference(ISIN, "ETF");
    tradingException(
            "proposal-ite-22",
            "\"orderVenue\": \"SEB\", \"fastSell\": false",
            "2026-12-07",
            SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());

    tradingExceptionWithdrawal(
            "proposal-ite-23",
            "[\"ORDER_VENUE\"]",
            "2026-12-09",
            new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2"))
        .andExpect(status().isCreated());

    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2026-12-09")))
        .containsExactly(
            Map.entry(
                ISIN,
                new InstrumentTradingException(
                    ISIN,
                    LocalDate.parse("2026-12-09"),
                    null,
                    false,
                    changeIdOf("proposal-ite-23"))));
  }

  @Test
  void aWithdrawalWithNothingInForceToWithdrawOrDatedBeforeTheLatestExceptionIsRefused()
      throws Exception {
    inTheInstrumentReference(ISIN, "ETF");
    tradingExceptionWithdrawal(
            "proposal-ite-24", "[\"ORDER_VENUE\"]", "2026-12-07", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isBadRequest());
    tradingException(
            "proposal-ite-25", "\"fastSell\": false", "2026-12-10", SECOND_APPROVER_STATEMENT)
        .andExpect(status().isCreated());
    var nextApproval = new StatedOperator(SECOND_APPROVER, "Second Approver", "statement-2");

    tradingExceptionWithdrawal("proposal-ite-26", "[\"ORDER_VENUE\"]", "2026-12-12", nextApproval)
        .andExpect(status().isBadRequest());
    tradingExceptionWithdrawal("proposal-ite-27", "[]", "2026-12-12", nextApproval)
        .andExpect(status().isBadRequest());
    tradingExceptionWithdrawal("proposal-ite-28", "[\"FAST_SELL\"]", "2026-12-08", nextApproval)
        .andExpect(status().isConflict());

    assertThat(changes()).hasSize(1);
    assertThat(tradingExceptions.inForceOn(LocalDate.parse("2027-01-01")).get(ISIN))
        .extracting(InstrumentTradingException::orderVenue, InstrumentTradingException::fastSell)
        .containsExactly(null, false);
  }

  private ResultActions tradingExceptionWithdrawal(
      String proposalId, String settings, String effectiveDate, StatedOperator operator)
      throws Exception {
    return change(
        "instrument-trading-exceptions/withdrawals",
        """
        {"isin": "%s", "effectiveDate": "%s", "settings": %s, "evidence": %s}"""
            .formatted(ISIN, effectiveDate, settings, evidence(proposalId, SECOND_APPROVER)),
        operator);
  }

  private String changeTypeOf(String proposalId) {
    return jdbcClient
        .sql(
            "SELECT change_type FROM investment_parameter_change WHERE dashboard_proposal_id = :id")
        .param("id", proposalId)
        .query(String.class)
        .single();
  }

  private ResultActions tradingException(
      String proposalId, String setting, String effectiveDate, StatedOperator operator)
      throws Exception {
    return change(
        "instrument-trading-exceptions/versions",
        """
        {"isin": "%s", "effectiveDate": "%s", %s, "evidence": %s}"""
            .formatted(ISIN, effectiveDate, setting, evidence(proposalId, SECOND_APPROVER)),
        operator);
  }

  private long changeIdOf(String proposalId) {
    return jdbcClient
        .sql("SELECT id FROM investment_parameter_change WHERE dashboard_proposal_id = :id")
        .param("id", proposalId)
        .query(Long.class)
        .single();
  }

  private void inTheInstrumentReference(String isin, String type) {
    jdbcClient
        .sql(
            """
            INSERT INTO instrument_reference (isin, display_name, instrument_type, asset_class)
            VALUES (:isin, :isin, :type, 'equity')
            """)
        .param("isin", isin)
        .param("type", type)
        .update();
  }

  @Test
  void everyStoredParameterIsOneACheckReadsOrIsRetired() {
    var known = Arrays.stream(InvestmentParameter.values()).map(Enum::name).toList();
    var retired =
        jdbcClient
            .sql("SELECT parameter_name FROM investment_parameter_retirement")
            .query(String.class)
            .list();

    assertThat(retired)
        .containsExactlyInAnyOrder(
            "FUND_VALUE_INTEGRITY_DEUTSCHE_BOERSE_ROUNDING_ALLOWANCE",
            "R16_BUFFER_PERCENT",
            "R16_ROUNDING_STEP")
        .doesNotContainAnyElementsOf(known);
    assertThat(
            jdbcClient
                .sql("SELECT DISTINCT parameter_name FROM investment_parameter")
                .query(String.class)
                .list())
        .allSatisfy(name -> assertThat(name).isIn(union(known, retired)));
  }

  private static List<String> union(List<String> known, List<String> retired) {
    return Stream.concat(known.stream(), retired.stream()).toList();
  }

  private ResultActions versionOf(String parameter, String value) throws Exception {
    return change(
        "versions",
        """
        {"parameter": "%s", "effectiveDate": "2026-12-07", "value": %s, "evidence": %s}"""
            .formatted(parameter, value, evidence("proposal-0", FIRST_APPROVER, SECOND_APPROVER)),
        SECOND_APPROVER_STATEMENT);
  }

  private ResultActions versionApprovedOnlyBy(String parameter, String proposalId)
      throws Exception {
    return change(
        "versions",
        """
        {"parameter": "%s", "effectiveDate": "2026-12-07", "value": 0.0375, "evidence": %s}"""
            .formatted(parameter, evidence(proposalId, SECOND_APPROVER)),
        SECOND_APPROVER_STATEMENT);
  }

  private ResultActions versionProposedAlone(
      String parameter, String proposalId, StatedOperator operator) throws Exception {
    return change(
        "versions",
        """
        {"parameter": "%s", "effectiveDate": "2026-12-07", "value": 0.0375, "evidence": %s}"""
            .formatted(parameter, evidence(proposalId)),
        operator);
  }

  private ResultActions change(String path, String body, StatedOperator operator) throws Exception {
    return mockMvc.perform(
        post("/admin/investment-parameters/" + path)
            .requestAttr(StatedOperator.ATTRIBUTE, operator)
            .contentType(APPLICATION_JSON)
            .content(body));
  }

  private static String evidence(String proposalId, String... approvers) {
    var approvals =
        Arrays.stream(approvers)
            .map(
                approver ->
                    """
                    {"email": "%s", "name": "Approver", "at": "2026-12-04T21:00:00Z"}"""
                        .formatted(approver))
            .collect(Collectors.joining(", "));
    return """
        {"proposalId": "%s", "reason": "Fewer false alarms",
         "changeSource": {"type": "DECISION", "reference": "Investment committee 2026-12-01"},
         "proposal": {"email": "%s", "name": "Proposer", "at": "2026-12-04T20:00:00Z"},
         "approvals": [%s]}"""
        .formatted(proposalId, PROPOSER, approvals);
  }

  private void insertIsinValue(InvestmentParameter parameter, String value) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter (effective_date, parameter_name, isin, numeric_value)
            VALUES (DATE '2026-01-01', :name, :isin, :value)
            """)
        .param("name", parameter.name())
        .param("isin", ISIN)
        .param("value", new BigDecimal(value))
        .update();
  }

  private void sourceIs(InvestmentParameter parameter, String sourceType) {
    jdbcClient
        .sql(
            """
            UPDATE investment_parameter_source
            SET source_type = :sourceType, source_document = 'Decision of 2026-12-01'
            WHERE parameter_name = :name
            """)
        .param("sourceType", sourceType)
        .param("name", parameter.name())
        .update();
  }

  private List<Tuple> changes() {
    return jdbcClient
        .sql(
            """
            SELECT c.parameter_name, c.fund_code, c.isin, c.effective_date, c.change_type,
                   c.reason, c.change_source_type, c.change_source_reference,
                   c.dashboard_proposal_id, c.proposed_by, c.requested_by,
                   c.operator_statement_id
            FROM investment_parameter_change c
            ORDER BY c.id
            """)
        .query(
            (rs, rowNum) ->
                tuple(
                    rs.getString(1),
                    rs.getString(2),
                    rs.getString(3),
                    rs.getObject(4, LocalDate.class),
                    rs.getString(5),
                    rs.getString(6),
                    rs.getString(7),
                    rs.getString(8),
                    rs.getString(9),
                    rs.getString(10),
                    rs.getString(11),
                    rs.getString(12)))
        .list();
  }

  private List<Tuple> approvals() {
    return jdbcClient
        .sql(
            """
            SELECT approval_number, approved_by
            FROM investment_parameter_change_approval
            ORDER BY change_id, approval_number
            """)
        .query((rs, rowNum) -> tuple(rs.getInt(1), rs.getString(2)))
        .list();
  }

  private List<Tuple> unitThresholdsOf(String fund) {
    return jdbcClient
        .sql(
            """
            SELECT effective_date, warning_units, fail_units, change_id
            FROM investment_unit_reconciliation_threshold
            WHERE fund_code = :fund
            ORDER BY effective_date, id
            """)
        .param("fund", fund)
        .query(
            (rs, rowNum) ->
                tuple(
                    rs.getObject(1, LocalDate.class),
                    rs.getBigDecimal(2).toPlainString(),
                    rs.getBigDecimal(3).toPlainString(),
                    rs.getObject(4) != null))
        .list();
  }
}
