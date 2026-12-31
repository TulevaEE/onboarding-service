package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.check.tracking.NavReportHoldingsTest.Publication.HELD;
import static ee.tuleva.onboarding.investment.check.tracking.NavReportHoldingsTest.Publication.SENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.InvestmentStackConfiguration;
import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(InvestmentStackConfiguration.class)
class NavReportHoldingsTest {

  private static final LocalDate NAV_DATE = LocalDate.of(2026, 12, 23);
  private static final LocalDate PRICE_DATE = LocalDate.of(2026, 12, 22);

  enum Publication {
    SENT,
    HELD
  }

  @Autowired NavReportHoldings navReportHoldings;
  @Autowired NavReportRepository navReportRepository;

  @Test
  void readsTheSecuritiesLinesOfTheFundsCalculationForTheDate() {
    var calculation = UUID.randomUUID();
    store(TUV100, NAV_DATE, calculation, "SECURITY", "ISIN_A", "14.50", PRICE_DATE, "1450", SENT);
    store(TUV100, NAV_DATE, calculation, "SECURITY", "ISIN_B", "39.40", NAV_DATE, "3940", SENT);
    store(TUV100, NAV_DATE, calculation, "CASH", null, null, null, "100", SENT);
    store(TKF100, NAV_DATE, UUID.randomUUID(), "SECURITY", "ISIN_C", "1", NAV_DATE, "1", SENT);
    store(TUV100, PRICE_DATE, UUID.randomUUID(), "SECURITY", "ISIN_D", "1", PRICE_DATE, "1", SENT);

    assertThat(navReportHoldings.find(TUV100, NAV_DATE).lines())
        .usingRecursiveFieldByFieldElementComparator(
            RecursiveComparisonConfiguration.builder()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .build())
        .containsExactlyInAnyOrder(
            new Line(
                "ISIN_A",
                new BigDecimal("100"),
                new BigDecimal("14.50"),
                PRICE_DATE,
                new BigDecimal("1450")),
            new Line(
                "ISIN_B",
                new BigDecimal("100"),
                new BigDecimal("39.40"),
                NAV_DATE,
                new BigDecimal("3940")));
  }

  @Test
  void readsTheLatestCalculationEvenWhileItIsHeldBeforeItIsPublished() {
    store(
        TUV100,
        NAV_DATE,
        UUID.randomUUID(),
        "SECURITY",
        "ISIN_A",
        "14.50",
        PRICE_DATE,
        "1450",
        SENT);
    store(
        TUV100, NAV_DATE, UUID.randomUUID(), "SECURITY", "ISIN_A", "14.10", NAV_DATE, "1410", HELD);

    assertThat(navReportHoldings.find(TUV100, NAV_DATE).lines())
        .extracting(Line::price)
        .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .containsExactly(new BigDecimal("14.10"));
  }

  @Test
  void findsNoLinesForADateWithoutANav() {
    assertThat(navReportHoldings.find(TUV100, NAV_DATE).lines()).isEmpty();
  }

  private void store(
      TulevaFund fund,
      LocalDate navDate,
      UUID calculationId,
      String accountType,
      @Nullable String isin,
      @Nullable String price,
      @Nullable LocalDate priceDate,
      String marketValue,
      Publication publication) {
    navReportRepository.save(
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode(fund.getCode())
            .accountType(accountType)
            .accountName(accountType + " " + isin)
            .accountId(isin)
            .quantity(
                price == null ? null : new BigDecimal(marketValue).divide(new BigDecimal(price)))
            .marketPrice(price == null ? null : new BigDecimal(price))
            .priceDate(priceDate)
            .marketValue(new BigDecimal(marketValue))
            .calculationId(calculationId)
            .publishedAt(
                publication == SENT ? navDate.plusDays(1).atTime(13, 20).toInstant(UTC) : null)
            .build());
  }
}
