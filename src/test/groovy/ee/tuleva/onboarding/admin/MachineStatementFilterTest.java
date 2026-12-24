package ee.tuleva.onboarding.admin;

import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_ACTOR;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_KEY_ID;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.MACHINE_PATH;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.PATH;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.claims;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.machineClaims;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.sha256;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signedByTheDashboard;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signedByTheMachine;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.time.ZoneOffset.UTC;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(MachineStatementFilterTest.StatedEcho.class)
@Import({
  OperatorStatementConfiguration.class,
  OperatorStatementVerifier.class,
  MachineStatementFilterTest.StatedEcho.class,
  MachineStatementFilterTest.FixedClockConfig.class
})
@TestPropertySource(
    properties = {
      "admin.operator-statement.public-keys.dashboard-test=classpath:admin/test-dashboard-public-key.pem",
      "admin.operator-statement.machine-keys.officialvaluestest.public-key=classpath:admin/test-official-values-public-key.pem",
      "admin.operator-statement.machine-keys.officialvaluestest.path=/admin/official-values/check"
    })
@WithMockUser
class MachineStatementFilterTest {

  private static final Instant NOW = Instant.parse("2026-12-05T09:30:00Z");
  private static final byte[] BODY = "{\"kind\":\"FUND_LIMIT\"}".getBytes(US_ASCII);

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @RestController
  static class StatedEcho {

    @PostMapping({MACHINE_PATH, PATH})
    String echo(
        @RequestAttribute(name = StatedMachine.ATTRIBUTE, required = false)
            @Nullable StatedMachine machine,
        @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
            @Nullable StatedOperator operator,
        @RequestBody String body) {
      return "machine="
          + (machine == null ? "none" : machine.keyId() + " " + machine.actor())
          + ", operator="
          + (operator == null ? "none" : operator.email());
    }
  }

  @Autowired private MockMvc mockMvc;

  @MockitoBean private JdbcOperatorStatementUses uses;

  @BeforeEach
  void everyStatementIsAFirstUse() {
    given(uses.firstUse(anyString())).willReturn(true);
  }

  @Test
  void aMachineStatementOnItsOwnPathReachesTheHandlerAsTheStatedMachineAndNotAsAnOperator()
      throws Exception {
    mockMvc
        .perform(
            post(MACHINE_PATH)
                .with(csrf())
                .header(
                    "X-Operator-Statement", signedByTheMachine(machineClaims(NOW, BODY).build()))
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .string("machine=" + MACHINE_KEY_ID + " " + MACHINE_ACTOR + ", operator=none"));
  }

  @Test
  void aMachineStatementOnAnOperatorEndpointIsUnauthorized() throws Exception {
    var statement = signedByTheMachine(machineClaims(NOW, BODY).claim("path", PATH).build());

    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anOperatorStatementOnTheMachinePathReachesTheHandlerOnlyAsAnOperator() throws Exception {
    var statement =
        signedByTheDashboard(
            claims(NOW).claim("path", MACHINE_PATH).claim("body_sha256", sha256(BODY)).build());

    mockMvc
        .perform(
            post(MACHINE_PATH)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(content().string("machine=none, operator=operator@tuleva.ee"));
  }
}
