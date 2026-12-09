package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.transaction.CommandOutcome.StoppedByInputGates;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import({
  TransactionCommandController.class,
  TransactionCommandRunner.class,
  TradePrepInputGateNotifier.class,
  AdminTokenAuthenticator.class,
  StatementDrivenTransactionCommandIT.Tokens.class
})
@TestPropertySource(
    properties = "investment-operations.trade-page-url=https://trade-page.invalid/trades")
@Transactional(propagation = NOT_SUPPORTED)
class StatementDrivenTransactionCommandIT {

  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 12, 4);
  private static final StatedOperator THE_DASHBOARDS_STATED_PERSON =
      new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1");

  @TestConfiguration
  static class Tokens {

    @Bean
    AdminTokenProperties adminTokenProperties() {
      return new AdminTokenProperties(
          "shared-token", "ops-token", Map.of("operator-7", "operator-7-token"));
    }

    @Bean
    Clock clock() {
      return Clock.systemUTC();
    }
  }

  @MockitoBean TransactionPreparationService preparationService;
  @MockitoBean TradePrepSummaryNotifier summaryNotifier;
  @MockitoBean TransactionAdminService adminService;
  @MockitoBean DayFilesPreviewService previewService;
  @MockitoBean OperationsNotificationService notificationService;

  @Autowired TransactionCommandController controller;
  @Autowired JdbcClient jdbcClient;

  MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    given(preparationService.processCommand(any()))
        .willReturn(
            new StoppedByInputGates(TUK75, AS_OF_DATE, List.of(new NoR45Loaded(AS_OF_DATE))));
  }

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM investment_transaction_command").update();
  }

  @Test
  void aCalculationThePersonTheDashboardStatedRanIsRecordedAsThemAndNamesThemOnTheGateStop()
      throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .requestAttr(StatedOperator.ATTRIBUTE, THE_DASHBOARDS_STATED_PERSON)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-12-04"}
                    """))
        .andExpect(status().isOk());

    assertThat(commands()).containsExactly(tuple("TUK75", "operator@tuleva.ee"));
    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 TUK75 tehingute mustandit ei tehtud (2026-12-04). Käivita ettevalmistus uuesti, kui sisend on korras:
            %s
            Käivitas: Test Operator
            Tehingukorraldused: https://trade-page.invalid/trades\
            """
                .formatted(new NoR45Loaded(AS_OF_DATE).slackLine()),
            INVESTMENT);
  }

  @Test
  void aCalculationATokenHolderRanIsRecordedInTheTokenHoldersName() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-commands")
                .header("X-Admin-Token", "operator-7-token")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"fund": "TUK75", "mode": "REBALANCE", "asOfDate": "2026-12-04"}
                    """))
        .andExpect(status().isOk());

    assertThat(commands()).containsExactly(tuple("TUK75", "operator-7"));
  }

  private List<Tuple> commands() {
    return jdbcClient
        .sql("SELECT fund_code, actor FROM investment_transaction_command")
        .query((rs, rowNum) -> tuple(rs.getString("fund_code"), rs.getString("actor")))
        .list();
  }
}
