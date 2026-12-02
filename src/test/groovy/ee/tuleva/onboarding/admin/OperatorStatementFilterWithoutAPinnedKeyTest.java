package ee.tuleva.onboarding.admin;

import static ee.tuleva.onboarding.admin.TestOperatorStatements.BODY;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.PATH;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.claims;
import static ee.tuleva.onboarding.admin.TestOperatorStatements.signedByTheDashboard;
import static org.mockito.BDDMockito.then;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OperatorStatementFilterTest.StatedOperatorEcho.class)
@Import({
  OperatorStatementConfiguration.class,
  OperatorStatementVerifier.class,
  OperatorStatementFilterTest.StatedOperatorEcho.class,
  OperatorStatementFilterTest.FixedClockConfig.class
})
@WithMockUser
class OperatorStatementFilterWithoutAPinnedKeyTest {

  private static final Instant NOW = Instant.parse("2026-12-02T09:30:00Z");

  @Autowired private MockMvc mockMvc;

  @MockitoBean private JdbcOperatorStatementUses uses;

  @Test
  void aSignedSendIsUnauthorizedWhileNoDashboardKeyIsPinned() throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .header("X-Operator-Statement", signedByTheDashboard(claims(NOW).build()))
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());
    then(uses).shouldHaveNoInteractions();
  }
}
