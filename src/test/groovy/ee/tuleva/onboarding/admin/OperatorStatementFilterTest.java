package ee.tuleva.onboarding.admin;

import static ee.tuleva.onboarding.admin.TestOperatorStatements.BODY;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.OPERATOR;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.OPERATOR_NAME;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.PATH;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.claims;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.sha256;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signedByTheDashboard;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.time.ZoneOffset.UTC;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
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
import org.springframework.util.FileCopyUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(OperatorStatementFilterTest.StatedOperatorEcho.class)
@Import({
  OperatorStatementConfiguration.class,
  OperatorStatementVerifier.class,
  OperatorStatementFilterTest.StatedOperatorEcho.class,
  OperatorStatementFilterTest.FixedClockConfig.class
})
@TestPropertySource(
    properties = {
      "admin.operator-statement.public-keys.dashboard-test=classpath:admin/test-dashboard-public-key.pem",
      "admin.operator-statement.max-body-size=64B"
    })
@WithMockUser
class OperatorStatementFilterTest {

  private static final Instant NOW = Instant.parse("2026-12-02T09:30:00Z");
  private static final String NON_ADMIN_PATH = "/v1/stated-operator-echo";
  private static final String STATED = OPERATOR_NAME + " <" + OPERATOR + ">";
  private static final int MAX_BODY_BYTES = 64;

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @RestController
  static class StatedOperatorEcho {

    @PostMapping({PATH, NON_ADMIN_PATH})
    String echo(
        @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
            @Nullable StatedOperator statedOperator,
        @RequestBody String body) {
      return actorOf(statedOperator) + " " + body;
    }

    @PostMapping("/admin/stated-operator-echo/reader")
    String echoThroughAReader(
        @RequestAttribute(name = StatedOperator.ATTRIBUTE, required = false)
            @Nullable StatedOperator statedOperator,
        HttpServletRequest request)
        throws IOException {
      return actorOf(statedOperator) + " " + FileCopyUtils.copyToString(request.getReader());
    }

    private static String actorOf(@Nullable StatedOperator statedOperator) {
      return statedOperator == null
          ? "nobody"
          : statedOperator.name() + " <" + statedOperator.email() + ">";
    }
  }

  @Autowired private MockMvc mockMvc;

  @MockitoBean private JdbcOperatorStatementUses uses;

  @BeforeEach
  void everyStatementIsAFirstUse() {
    given(uses.firstUse(anyString())).willReturn(true);
  }

  @Test
  void aRequestWithAValidStatementReachesTheHandlerAsTheStatedOperatorWithItsBodyIntact()
      throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", signedByTheDashboard(claims(NOW).build()))
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(content().string(STATED + " " + new String(BODY, US_ASCII)));
  }

  @Test
  void aHandlerReadingTheBodyThroughAReaderSeesItIntact() throws Exception {
    var path = "/admin/stated-operator-echo/reader";
    var statement = signedByTheDashboard(claims(NOW).claim("path", path).build());

    mockMvc
        .perform(
            post(path)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(content().string(STATED + " " + new String(BODY, US_ASCII)));
  }

  @Test
  void aBodyOverTheCapIsRefusedAsTooLargeWithoutVerifyingTheStatement() throws Exception {
    var body = "x".repeat(MAX_BODY_BYTES + 1).getBytes(US_ASCII);
    var statement = signedByTheDashboard(claims(NOW).claim("body_sha256", sha256(body)).build());

    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isPayloadTooLarge());
    then(uses).should(never()).firstUse(anyString());
  }

  @Test
  void aBodyExactlyAtTheCapIsVerified() throws Exception {
    var body = "x".repeat(MAX_BODY_BYTES).getBytes(US_ASCII);
    var statement = signedByTheDashboard(claims(NOW).claim("body_sha256", sha256(body)).build());

    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(content().string(STATED + " " + new String(body, US_ASCII)));
  }

  @Test
  void aRequestWhoseBodyDiffersFromTheStatedOneIsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", signedByTheDashboard(claims(NOW).build()))
                .contentType(APPLICATION_JSON)
                .content("{\"batches\":[{\"id\":8,\"version\":3}]}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aQueryStringTheStatementDoesNotCoverIsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post(PATH + "?batch=8")
                .with(csrf())
                .header("X-Operator-Statement", signedByTheDashboard(claims(NOW).build()))
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());
    then(uses).should(never()).firstUse(anyString());
  }

  @Test
  void aStatementCoveringTheQueryStringIsVerified() throws Exception {
    var statement = signedByTheDashboard(claims(NOW).claim("path", PATH + "?batch=8").build());

    mockMvc
        .perform(
            post(PATH + "?batch=8")
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(content().string(STATED + " " + new String(BODY, US_ASCII)));
  }

  @Test
  void aReplayedStatementIsUnauthorized() throws Exception {
    var statement = signedByTheDashboard(claims(NOW).build());
    given(uses.firstUse(anyString())).willReturn(true, false);

    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk());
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
  void aRequestWithoutAStatementReachesTheHandlerWithNoStatedOperator() throws Exception {
    mockMvc
        .perform(post(PATH).with(csrf()).contentType(APPLICATION_JSON).content(BODY))
        .andExpect(status().isOk())
        .andExpect(content().string("nobody " + new String(BODY, US_ASCII)));
  }

  @Test
  void aStatementOutsideTheAdminPathsIsIgnored() throws Exception {
    var statement = signedByTheDashboard(claims(NOW).claim("path", NON_ADMIN_PATH).build());

    mockMvc
        .perform(
            post(NON_ADMIN_PATH)
                .with(csrf())
                .header("X-Operator-Statement", statement)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(content().string("nobody " + new String(BODY, US_ASCII)));
    then(uses).should(never()).firstUse(anyString());
  }
}
