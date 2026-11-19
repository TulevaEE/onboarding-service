package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CurrentDayBankReportController.class)
@TestPropertySource(properties = "admin.api-token=valid-token")
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
class CurrentDayBankReportControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private CurrentDayBankReportRefresh currentDayBankReportRefresh;

  @Test
  void requestingTheCurrentDayBankReportsOfAFundIsAcceptedAtOnce() throws Exception {
    mockMvc
        .perform(
            post("/admin/funds/TKF100/current-day-bank-report-refresh")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isAccepted());

    then(currentDayBankReportRefresh).should().requestFor(TKF100);
  }

  @Test
  void aRequestWithAnInvalidAdminTokenIsRefusedAndRequestsNoReport() throws Exception {
    mockMvc
        .perform(
            post("/admin/funds/TKF100/current-day-bank-report-refresh")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    then(currentDayBankReportRefresh).shouldHaveNoInteractions();
  }
}
