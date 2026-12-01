package ee.tuleva.onboarding.epis.status;

import static ee.tuleva.onboarding.epis.status.EpisStatus.DEGRADED;
import static ee.tuleva.onboarding.epis.status.EpisStatus.HEALTHY;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.auth.jwt.JwtTokenUtil;
import ee.tuleva.onboarding.auth.principal.PrincipalService;
import ee.tuleva.onboarding.config.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(EpisStatusController.class)
@Import(SecurityConfiguration.class)
class EpisStatusControllerTest {

  @Autowired private MockMvc mvc;
  @MockitoBean private EpisCallMonitor episCallMonitor;
  @MockitoBean private JwtTokenUtil jwtTokenUtil;
  @MockitoBean private PrincipalService principalService;

  @Test
  void anyoneMaySeeThatEpisIsDegraded() throws Exception {
    given(episCallMonitor.status()).willReturn(DEGRADED);

    mvc.perform(get("/v1/status"))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"epis\":\"DEGRADED\"}", true));
  }

  @Test
  void anyoneMaySeeThatEpisIsHealthy() throws Exception {
    given(episCallMonitor.status()).willReturn(HEALTHY);

    mvc.perform(get("/v1/status"))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"epis\":\"HEALTHY\"}", true));
  }
}
