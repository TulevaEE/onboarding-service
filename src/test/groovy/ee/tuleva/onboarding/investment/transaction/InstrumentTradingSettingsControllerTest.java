package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.config.InstrumentTradingException;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InstrumentTradingSettingsController.class)
@TestPropertySource(properties = "admin.api-token=valid-token")
@Import({
  AdminTokenAuthenticator.class,
  AdminTokenConfiguration.class,
  InstrumentTradingSettings.class,
  InstrumentTradingSettingsControllerTest.FixedClock.class
})
@WithMockUser
class InstrumentTradingSettingsControllerTest {

  private static final LocalDate TALLINN_TODAY = LocalDate.of(2026, 12, 10);

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-12-09T22:30:00Z"), ZoneOffset.UTC);
    }
  }

  @Autowired private MockMvc mockMvc;

  @MockitoBean private InstrumentReferenceRepository instruments;
  @MockitoBean private InstrumentTradingExceptions exceptions;

  @Test
  void everyActiveEtfAndFundIsListedWithItsDefaultAndTheExceptionInForceToday() throws Exception {
    given(instruments.findAllByOrderByIdAsc())
        .willReturn(
            List.of(
                instrument("IE0000000001").displayName("An ETF").instrumentType("ETF").build(),
                instrument("IE0000000002")
                    .displayName("An ETF on SEB")
                    .instrumentType("ETF")
                    .build(),
                instrument("LU0000000001").displayName("A fund").instrumentType("FUND").build(),
                instrument("XS0000000001").displayName("A bond").instrumentType("BOND").build(),
                instrument("IE0000000003")
                    .displayName("A retired ETF")
                    .instrumentType("ETF")
                    .active(false)
                    .build()));
    given(exceptions.inForceOn(TALLINN_TODAY))
        .willReturn(
            Map.of(
                "IE0000000002",
                new InstrumentTradingException(
                    "IE0000000002", LocalDate.of(2026, 12, 1), "SEB", false, 7L)));

    mockMvc
        .perform(
            get("/admin/investment-parameters/instrument-trading-settings")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [
                      {"isin": "IE0000000001", "name": "An ETF", "instrumentType": "ETF",
                       "defaultOrderVenue": "FT", "defaultFastSell": true,
                       "orderVenue": "FT", "fastSell": true, "exception": null},
                      {"isin": "IE0000000002", "name": "An ETF on SEB", "instrumentType": "ETF",
                       "defaultOrderVenue": "FT", "defaultFastSell": true,
                       "orderVenue": "SEB", "fastSell": false,
                       "exception": {"isin": "IE0000000002", "effectiveDate": "2026-12-01",
                                     "orderVenue": "SEB", "fastSell": false, "changeId": 7}},
                      {"isin": "LU0000000001", "name": "A fund", "instrumentType": "FUND",
                       "defaultOrderVenue": "SEB", "defaultFastSell": false,
                       "orderVenue": "SEB", "fastSell": false, "exception": null}
                    ]
                    """,
                    JsonCompareMode.STRICT));
  }

  @Test
  void theSettingsOfAnotherDayReadTheExceptionsInForceThatDay() throws Exception {
    given(instruments.findAllByOrderByIdAsc())
        .willReturn(
            List.of(
                instrument("LU0000000001").displayName("A fund").instrumentType("FUND").build()));
    given(exceptions.inForceOn(LocalDate.of(2027, 1, 4)))
        .willReturn(
            Map.of(
                "LU0000000001",
                new InstrumentTradingException(
                    "LU0000000001", LocalDate.of(2027, 1, 4), null, true, 8L)));

    mockMvc
        .perform(
            get("/admin/investment-parameters/instrument-trading-settings")
                .param("date", "2027-01-04")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"isin": "LU0000000001", "orderVenue": "SEB", "fastSell": true}]
                    """,
                    JsonCompareMode.LENIENT));
  }

  @Test
  void aRequestWithoutATokenOrOperatorStatementIsRefusedBeforeAnythingIsRead() throws Exception {
    mockMvc
        .perform(get("/admin/investment-parameters/instrument-trading-settings"))
        .andExpect(status().isUnauthorized());

    then(instruments).shouldHaveNoInteractions();
    then(exceptions).shouldHaveNoInteractions();
  }

  @Test
  void aRequestWithAnInvalidTokenIsRefusedBeforeAnythingIsRead() throws Exception {
    mockMvc
        .perform(
            get("/admin/investment-parameters/instrument-trading-settings")
                .header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    then(instruments).shouldHaveNoInteractions();
    then(exceptions).shouldHaveNoInteractions();
  }
}
