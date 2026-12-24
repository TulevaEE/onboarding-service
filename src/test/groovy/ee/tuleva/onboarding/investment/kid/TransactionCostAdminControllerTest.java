package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.AdminTokenValidator;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TransactionCostAdminController.class)
@Import(AdminTokenValidator.class)
@TestPropertySource(properties = {"admin.api-token=admin-token", "admin.ops-token=ops-token"})
@WithMockUser
class TransactionCostAdminControllerTest {

  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate FIRST_HALF_YEAR_ENDS = LocalDate.of(2026, 8, 1);
  private static final LocalDate END_OF_NOVEMBER = LocalDate.of(2026, 11, 30);

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TransactionCostService service;
  @MockitoBean private TransactionCostRepository repository;

  @Test
  void calculatesAndStoresTheActualCostsOfAPeriod() throws Exception {
    given(service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .willReturn(stored(null));

    mockMvc
        .perform(
            post("/admin/kid/TKF100/transaction-costs/actual")
                .with(csrf())
                .header("X-Admin-Token", "ops-token")
                .param("from", "2026-02-02")
                .param("to", "2026-11-30"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {
                      "id": 7,
                      "fund": "TKF100",
                      "kind": "ACTUAL_PERIOD",
                      "kidFigure": null,
                      "period": {
                        "from": "2026-02-02",
                        "to": "2026-11-30",
                        "totalCosts": 900.00000000,
                        "days": 302,
                        "costRate": 0.000045
                      },
                      "trades": [
                        { "executionId": 11, "isin": "IE000F60HVH9", "implicitCost": 2.00 }
                      ]
                    }
                    """));
  }

  @Test
  void calculatesAndStoresTheKidFigure() throws Exception {
    var figure =
        new KidTransactionCostFigure(
            period(LAUNCH, FIRST_HALF_YEAR_ENDS), new BigDecimal("0.6"), new BigDecimal("0.00009"));
    given(service.calculateAndStoreKidFigure(TKF100, END_OF_NOVEMBER)).willReturn(stored(figure));

    mockMvc
        .perform(
            post("/admin/kid/TKF100/transaction-costs/kid-figure")
                .with(csrf())
                .header("X-Admin-Token", "ops-token")
                .param("dataDate", "2026-11-30"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {
                      "kind": "KID_FIGURE",
                      "kidFigure": {
                        "actualHalfYears": 1,
                        "estimatedYears": 2.5,
                        "figure": 0.0000600000000000000,
                        "printedFigure": 0.0001
                      }
                    }
                    """));
  }

  @Test
  void answersAnInvalidPeriodWithABadRequest() throws Exception {
    willThrow(new InvalidKidRequestException("Period has not ended yet"))
        .given(service)
        .calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER);

    mockMvc
        .perform(
            post("/admin/kid/TKF100/transaction-costs/actual")
                .with(csrf())
                .header("X-Admin-Token", "ops-token")
                .param("from", "2026-02-02")
                .param("to", "2026-11-30"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void answersARefusedCalculationWithAConflict() throws Exception {
    willThrow(new KidCalculationRefusedException("No arrival price"))
        .given(service)
        .calculateAndStoreKidFigure(TKF100, END_OF_NOVEMBER);

    mockMvc
        .perform(
            post("/admin/kid/TKF100/transaction-costs/kid-figure")
                .with(csrf())
                .header("X-Admin-Token", "ops-token")
                .param("dataDate", "2026-11-30"))
        .andExpect(status().isConflict());
  }

  @Test
  void rejectsAnUnknownToken() throws Exception {
    mockMvc
        .perform(
            post("/admin/kid/TKF100/transaction-costs/actual")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .param("from", "2026-02-02")
                .param("to", "2026-11-30"))
        .andExpect(status().isUnauthorized());

    verify(service, never()).calculateAndStoreActual(any(), any(), any());
  }

  @Test
  void readsAStoredCalculationOfTheFund() throws Exception {
    given(repository.findById(7)).willReturn(Optional.of(stored(null)));

    mockMvc
        .perform(get("/admin/kid/TKF100/transaction-costs/7").header("X-Admin-Token", "ops-token"))
        .andExpect(status().isOk())
        .andExpect(content().json("{ \"id\": 7, \"kind\": \"ACTUAL_PERIOD\" }"));
  }

  @Test
  void doesNotServeAnotherFundsCalculationUnderThisFund() throws Exception {
    given(repository.findById(7)).willReturn(Optional.of(stored(null)));

    mockMvc
        .perform(get("/admin/kid/TUK75/transaction-costs/7").header("X-Admin-Token", "ops-token"))
        .andExpect(status().isNotFound());
  }

  @Test
  void answersAMissingCalculationWithNotFound() throws Exception {
    given(repository.findById(8)).willReturn(Optional.empty());

    mockMvc
        .perform(get("/admin/kid/TKF100/transaction-costs/8").header("X-Admin-Token", "ops-token"))
        .andExpect(status().isNotFound());
  }

  private static StoredTransactionCost stored(KidTransactionCostFigure figure) {
    return new StoredTransactionCost(
        7L,
        TKF100,
        period(LAUNCH, END_OF_NOVEMBER),
        figure,
        List.of(
            new TradeCost(
                11L,
                LocalDate.of(2026, 3, 2),
                "IE000F60HVH9",
                ETF,
                BUY,
                new BigDecimal("100"),
                new BigDecimal("10.02"),
                LocalDate.of(2026, 3, 2),
                new BigDecimal("10.00"),
                BigDecimal.ZERO)),
        Instant.parse("2026-12-03T07:00:00Z"));
  }

  private static PeriodTransactionCost period(LocalDate from, LocalDate to) {
    return new PeriodTransactionCost(
        from,
        to,
        new BigDecimal("900"),
        BigDecimal.ZERO,
        new BigDecimal("12000000"),
        new BigDecimal("20000000"));
  }
}
