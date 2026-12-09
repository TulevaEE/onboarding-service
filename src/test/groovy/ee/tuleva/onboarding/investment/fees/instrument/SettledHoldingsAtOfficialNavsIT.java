package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.DWS;
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.ECB_REFERENCE;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.investment.fees.rate.ValuedHoldings;
import ee.tuleva.onboarding.investment.officialnav.OfficialNav;
import ee.tuleva.onboarding.investment.officialnav.OfficialNavs;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.transaction.OpenTrade;
import ee.tuleva.onboarding.investment.transaction.OpenTradeSource;
import ee.tuleva.onboarding.investment.transaction.OpenTrades;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({SettledHoldingsAtOfficialNavs.class, HoldingReader.class, FundNavQueryService.class})
class SettledHoldingsAtOfficialNavsIT {

  private static final String ISIN = "ZZ0000000001";
  private static final String SECOND_ISIN = "ZZ0000000002";
  private static final LocalDate THURSDAY = LocalDate.of(2026, 11, 19);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 20);
  private static final LocalDate SUNDAY = LocalDate.of(2026, 11, 22);

  @MockitoBean private OpenTradeSource openTradeSource;
  @MockitoBean private OfficialNavs officialNavs;

  @Autowired private SettledHoldingsAtOfficialNavs settledHoldings;
  @Autowired private NavReportRepository navReportRepository;
  @Autowired private FundPositionRepository fundPositionRepository;

  @Test
  void everyFundsSettledUnitsAreValuedAtTheIssuersOfficialNavInEurosAtTheEcbRate() {
    everyFundPublishesOn(FRIDAY, Map.of(TUK75, "1000.000", TUV100, "500.000"));
    heldOn(FRIDAY, TUK75, SECOND_ISIN, "300.000");
    sebPositionOn(FRIDAY, ISIN, "1000.000");
    sebPositionOn(FRIDAY, SECOND_ISIN, "300.000");
    given(openTradeSource.openTrades(FRIDAY))
        .willReturn(
            Optional.of(
                new OpenTrades(
                    List.of(
                        new OpenTrade(
                            TUK75,
                            BUY,
                            new BigDecimal("1440.00"),
                            null,
                            ISIN,
                            FRIDAY.plusDays(3),
                            new BigDecimal("120.000"),
                            null)),
                    Set.of(),
                    List.of())));
    officialNavInEur(ISIN, FRIDAY, "11.87654321");
    officialNavInEur(SECOND_ISIN, THURSDAY, "2.00000000");

    var valued = settledHoldings.valuedOn(Set.of(ISIN, SECOND_ISIN), SUNDAY);

    assertThat(valued)
        .get()
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new ValuedHoldings(new BigDecimal("16989.6296298"), FRIDAY));
  }

  @Test
  void aFundsNegativeSettledUnitsCountAsItsNavUnitsRatherThanNettingAgainstAnotherFunds() {
    everyFundPublishesOn(FRIDAY, Map.of(TUK75, "110.000", TUV100, "500.000"));
    sebPositionOn(FRIDAY, ISIN, "100.000");
    given(openTradeSource.openTrades(FRIDAY))
        .willReturn(
            Optional.of(
                new OpenTrades(
                    List.of(
                        new OpenTrade(
                            TUK75,
                            BUY,
                            new BigDecimal("1440.00"),
                            null,
                            ISIN,
                            FRIDAY.plusDays(3),
                            new BigDecimal("120.000"),
                            null)),
                    Set.of(),
                    List.of())));
    officialNavInEur(ISIN, FRIDAY, "11.87654321");

    var valued = settledHoldings.valuedOn(Set.of(ISIN), SUNDAY);

    assertThat(valued)
        .get()
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new ValuedHoldings(new BigDecimal("7244.6913581"), FRIDAY));
  }

  @Test
  void anEtfNoFundHoldsCountsAsNothingWithoutNeedingAnOfficialNav() {
    everyFundPublishesOn(FRIDAY, Map.of(TUK75, "0.000"));

    var valued = settledHoldings.valuedOn(Set.of(ISIN), SUNDAY);

    assertThat(valued)
        .get()
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new ValuedHoldings(ZERO, null));
    then(officialNavs).shouldHaveNoInteractions();
  }

  @Test
  void aHeldEtfWithoutAnOfficialNavInEurosLeavesTheValueUnknown() {
    everyFundPublishesOn(FRIDAY, Map.of(TUK75, "1000.000"));
    given(officialNavs.latestInEurOnOrBefore(any(), any(), any())).willReturn(Optional.empty());

    assertThat(settledHoldings.valuedOn(Set.of(ISIN), SUNDAY)).isEmpty();
  }

  @Test
  void anOfficialNavOverAWeekOldLeavesTheValueUnknown() {
    everyFundPublishesOn(FRIDAY, Map.of(TUK75, "1000.000"));
    officialNavInEur(ISIN, SUNDAY.minusDays(8), "11.87654321");

    assertThat(settledHoldings.valuedOn(Set.of(ISIN), SUNDAY)).isEmpty();
  }

  @Test
  void aFundWithoutAPublishedNavInTheWeekLeavesTheValueUnknownRatherThanCountingItAsNothing() {
    heldOn(FRIDAY, TUK75, ISIN, "1000.000");
    officialNavInEur(ISIN, FRIDAY, "11.87654321");

    assertThat(settledHoldings.valuedOn(Set.of(ISIN), SUNDAY)).isEmpty();
  }

  private void everyFundPublishesOn(LocalDate navDate, Map<TulevaFund, String> unitsOfTheEtf) {
    for (var fund : TulevaFund.values()) {
      var units = unitsOfTheEtf.get(fund);
      if (units == null) {
        navReportRepository.save(
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(fund.getCode())
                .accountType("NAV")
                .accountName("Net asset value per unit")
                .marketValue(BigDecimal.ONE)
                .calculationId(UUID.randomUUID())
                .publishedAt(navDate.atTime(16, 0).toInstant(UTC))
                .build());
      } else {
        heldOn(navDate, fund, ISIN, units);
      }
    }
  }

  private void heldOn(LocalDate navDate, TulevaFund fund, String isin, String units) {
    navReportRepository.save(
        NavReportRow.builder()
            .navDate(navDate)
            .priceDate(navDate)
            .fundCode(fund.getCode())
            .accountType("SECURITY")
            .accountName("Synthetic holding")
            .accountId(isin)
            .quantity(new BigDecimal(units))
            .marketPrice(new BigDecimal("12.00"))
            .marketValue(new BigDecimal(units).multiply(new BigDecimal("12.00")))
            .calculationId(UUID.randomUUID())
            .publishedAt(navDate.atTime(16, 0).toInstant(UTC))
            .build());
  }

  private void sebPositionOn(LocalDate positionDate, String isin, String units) {
    fundPositionRepository.save(
        FundPosition.builder()
            .navDate(positionDate)
            .fund(TUK75)
            .accountType(SECURITY)
            .accountName("Synthetic holding " + isin)
            .accountId(isin)
            .quantity(new BigDecimal(units))
            .build());
  }

  private void officialNavInEur(String isin, LocalDate navDate, String nav) {
    given(officialNavs.latestInEurOnOrBefore(isin, SUNDAY, ECB_REFERENCE))
        .willReturn(
            Optional.of(
                new OfficialNav(
                    isin,
                    navDate,
                    new BigDecimal(nav),
                    "EUR",
                    DWS,
                    Instant.parse("2026-11-21T17:00:00Z"))));
  }
}
