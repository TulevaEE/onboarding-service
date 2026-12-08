package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.ScenarioKind.UNFAVOURABLE;
import static ee.tuleva.onboarding.investment.kid.WindowSource.SHORTER;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.json.JsonCompareMode.STRICT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.AdminTokenValidator;
import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import ee.tuleva.onboarding.investment.series.SeriesSegment;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(KidAdminController.class)
@Import(AdminTokenValidator.class)
@TestPropertySource(properties = {"admin.api-token=admin-token", "admin.ops-token=ops-token"})
@WithMockUser
class KidAdminControllerTest {

  private static final BigDecimal ONGOING_CHARGES = new BigDecimal("0.005");
  private static final YearMonth SEPTEMBER = YearMonth.of(2026, 9);
  private static final LocalDate VALID_FROM = LocalDate.of(2026, 10, 12);

  @Autowired private MockMvc mockMvc;

  @MockitoBean private KidFiguresService kidFiguresService;
  @MockitoBean private KidCostCompositionService kidCostCompositionService;

  @Test
  void servesTheFiguresToTheOpsTokenTheAgentGatewayHolds() throws Exception {
    given(kidFiguresService.figures(TKF100, ONGOING_CHARGES)).willReturn(figures());

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ongoingCharges", "0.005"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {
                      "fund": "TKF100",
                      "series": [{ "key": "MSCI_ACWI", "from": null }],
                      "periodStart": "2016-09-30",
                      "periodEnd": "2026-09-30",
                      "lastPriceDate": "2026-09-30",
                      "ongoingCharges": 0.005,
                      "recommendedHoldingPeriodYears": 5,
                      "exampleInvestmentEur": 10000,
                      "scenarios": [
                        {
                          "horizonYears": 5,
                          "kind": "UNFAVOURABLE",
                          "amountEur": 8620,
                          "averageReturnPerYear": -0.02929577,
                          "periodStart": "2025-09-30",
                          "periodEnd": "2026-09-30",
                          "window": "SHORTER",
                          "windowMonths": 12,
                          "unroundedAmountEur": 8618.55797059,
                          "printedAverageReturnPerYear": -0.0293
                        }
                      ],
                      "costs": [
                        {
                          "horizonYears": 1,
                          "totalCostsEur": 50,
                          "annualCostImpact": 0.0050,
                          "returnPerYearBeforeCosts": 0.0050,
                          "returnPerYearAfterCosts": 0.0000,
                          "unroundedTotalCostsEur": 50.25125628,
                          "unroundedAnnualCostImpact": 0.00502513,
                          "unroundedReturnPerYearBeforeCosts": 0.00502513,
                          "unroundedReturnPerYearAfterCosts": 0.00000000
                        }
                      ]
                    }
                    """,
                    STRICT));
  }

  @Test
  void servesTheFiguresToTheAdminTokenToo() throws Exception {
    given(kidFiguresService.figures(TKF100, ONGOING_CHARGES)).willReturn(figures());

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "admin-token")
                .param("ongoingCharges", "0.005"))
        .andExpect(status().isOk());
  }

  @Test
  void rejectsAnUnknownToken() throws Exception {
    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "wrong-token")
                .param("ongoingCharges", "0.005"))
        .andExpect(status().isUnauthorized());

    verify(kidFiguresService, never()).figures(any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"-0.0001", "0.05", "0.28", "0.99999999999999999"})
  void rejectsOngoingChargesThatAreNegativeOrLookLikeAPercentTypedAsAFraction(String charges)
      throws Exception {
    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ongoingCharges", charges))
        .andExpect(status().isBadRequest());

    verify(kidFiguresService, never()).figures(any(), any());
  }

  @Test
  void acceptsOngoingChargesOfZero() throws Exception {
    given(kidFiguresService.figures(TKF100, BigDecimal.ZERO)).willReturn(figures());

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ongoingCharges", "0"))
        .andExpect(status().isOk());
  }

  @Test
  void reportsARefusedCalculationAsAConflictTheGatewayRelays() throws Exception {
    willThrow(new KidCalculationRefusedException("Month-end close missing or stale"))
        .given(kidFiguresService)
        .figures(TKF100, ONGOING_CHARGES);

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ongoingCharges", "0.005"))
        .andExpect(status().isConflict());
  }

  @Test
  void servesANewKidsFiguresWithTheCostCompositionFromTheOcfCalculationAndTheTransactionCostFigure()
      throws Exception {
    given(kidCostCompositionService.figures(TKF100, SEPTEMBER, VALID_FROM, 7L))
        .willReturn(new ComposedKidFigures(figures(), composition()));

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ocfMonth", "2026-09")
                .param("validFrom", "2026-10-12")
                .param("transactionCostId", "7"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {
                      "fund": "TKF100",
                      "ongoingCharges": 0.005,
                      "costs": [{ "horizonYears": 1, "totalCostsEur": 50 }],
                      "composition": {
                        "ocf": {
                          "calculationId": 42,
                          "month": "2026-09",
                          "version": 1,
                          "validFrom": "2026-10-12",
                          "publishedOcf": 0.00450000,
                          "transactionCostRate": 0.00010000,
                          "managementAndOtherCosts": 0.00440000
                        },
                        "transactionCostId": 7,
                        "transactionCostDataDate": "2026-09-30",
                        "ongoingCharges": 0.005,
                        "managementAndOtherCosts": {
                          "rate": 0.0044,
                          "printedRate": 0.0044,
                          "costEur": 44,
                          "unroundedCostEur": 44.2
                        },
                        "transactionCosts": {
                          "rate": 0.0006,
                          "printedRate": 0.0006,
                          "costEur": 6,
                          "unroundedCostEur": 6.03
                        }
                      }
                    }
                    """));
  }

  @Test
  void refusesToMixOngoingChargesWithTheCostComposition() throws Exception {
    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ongoingCharges", "0.005")
                .param("ocfMonth", "2026-09")
                .param("validFrom", "2026-10-12")
                .param("transactionCostId", "7"))
        .andExpect(status().isBadRequest());

    verify(kidFiguresService, never()).figures(any(), any());
    verify(kidCostCompositionService, never()).figures(any(), any(), any(), anyLong());
  }

  @Test
  void anotherFundsOrAnActualPeriodsTransactionCostIdIsABadRequest() throws Exception {
    willThrow(new InvalidKidRequestException("No KID transaction cost calculation for the fund"))
        .given(kidCostCompositionService)
        .figures(TKF100, SEPTEMBER, VALID_FROM, 7L);

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ocfMonth", "2026-09")
                .param("validFrom", "2026-10-12")
                .param("transactionCostId", "7"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aRefusedOcfOrCalculationForANewKidIsAConflict() throws Exception {
    willThrow(new KidCalculationRefusedException("OCF for the KID refused"))
        .given(kidCostCompositionService)
        .figures(TKF100, SEPTEMBER, VALID_FROM, 7L);

    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "ops-token")
                .param("ocfMonth", "2026-09")
                .param("validFrom", "2026-10-12")
                .param("transactionCostId", "7"))
        .andExpect(status().isConflict());
  }

  @Test
  void theCostCompositionRejectsAnUnknownToken() throws Exception {
    mockMvc
        .perform(
            get("/admin/kid/TKF100")
                .header("X-Admin-Token", "wrong-token")
                .param("ocfMonth", "2026-09")
                .param("validFrom", "2026-10-12")
                .param("transactionCostId", "7"))
        .andExpect(status().isUnauthorized());

    verify(kidCostCompositionService, never()).figures(any(), any(), any(), anyLong());
  }

  private static CostComposition composition() {
    return new CostComposition(
        new OcfForANewKid(
            42L,
            SEPTEMBER,
            1,
            VALID_FROM,
            new BigDecimal("0.00450000"),
            new BigDecimal("0.00010000")),
        7L,
        LocalDate.of(2026, 9, 30),
        ONGOING_CHARGES,
        new CostComposition.Row(
            new BigDecimal("0.0044"),
            new BigDecimal("0.0044"),
            new BigDecimal("44"),
            new BigDecimal("44.2")),
        new CostComposition.Row(
            new BigDecimal("0.0006"),
            new BigDecimal("0.0006"),
            new BigDecimal("6"),
            new BigDecimal("6.03")));
  }

  private static KidFigures figures() {
    return new KidFigures(
        TKF100,
        List.of(new SeriesSegment("MSCI_ACWI", null)),
        LocalDate.of(2016, 9, 30),
        LocalDate.of(2026, 9, 30),
        LocalDate.of(2026, 9, 30),
        ONGOING_CHARGES,
        5,
        new BigDecimal("10000"),
        List.of(
            new KidScenario(
                5,
                UNFAVOURABLE,
                new BigDecimal("8620"),
                new BigDecimal("-0.02929577"),
                LocalDate.of(2025, 9, 30),
                LocalDate.of(2026, 9, 30),
                SHORTER,
                12,
                new BigDecimal("8618.55797059"),
                new BigDecimal("-0.0293"))),
        List.of(
            new KidCost(
                1,
                new BigDecimal("50"),
                new BigDecimal("0.0050"),
                new BigDecimal("0.0050"),
                new BigDecimal("0.0000"),
                new BigDecimal("50.25125628"),
                new BigDecimal("0.00502513"),
                new BigDecimal("0.00502513"),
                new BigDecimal("0.00000000"))));
  }
}
