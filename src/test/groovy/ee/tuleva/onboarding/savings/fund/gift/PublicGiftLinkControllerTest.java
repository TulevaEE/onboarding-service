package ee.tuleva.onboarding.savings.fund.gift;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.auth.jwt.JwtTokenUtil;
import ee.tuleva.onboarding.auth.principal.PrincipalService;
import ee.tuleva.onboarding.config.SecurityConfiguration;
import ee.tuleva.onboarding.user.UserService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PublicGiftLinkController.class)
@Import(SecurityConfiguration.class)
class PublicGiftLinkControllerTest {

  private static final String TOKEN = "ABCDEFGH12345678";

  @Autowired private MockMvc mvc;
  @MockitoBean private GiftLinkService giftLinkService;
  @MockitoBean private GiftPaymentService giftPaymentService;
  @MockitoBean private UserService userService;
  @MockitoBean private JwtTokenUtil jwtTokenUtil;
  @MockitoBean private PrincipalService principalService;

  @Test
  void aLinkWhoseRecipientNowHasFullLegalCapacityIsGoneWithoutSayingWhoItWasFor() throws Exception {
    given(giftLinkService.findOpenLink(TOKEN))
        .willThrow(new RecipientHasFullLegalCapacityException(UUID.randomUUID()));

    mvc.perform(get("/v1/gift-links/" + TOKEN))
        .andExpect(status().isGone())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().string(""));
  }

  @Test
  void payingThroughALinkWhoseRecipientNowHasFullLegalCapacityIsGone() throws Exception {
    given(giftPaymentService.startPayment(eq(TOKEN), any()))
        .willThrow(new RecipientHasFullLegalCapacityException(UUID.randomUUID()));

    mvc.perform(
            post("/v1/gift-links/" + TOKEN + "/payments")
                .contentType(APPLICATION_JSON)
                .content("{\"amount\":100,\"paymentChannel\":\"LHV\"}"))
        .andExpect(status().isGone())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().string(""));
  }
}
