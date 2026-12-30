package ee.tuleva.onboarding.savings.fund.nav.components;

import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.USUAL_CUTOFF;
import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.pricesStoredBy;
import static ee.tuleva.onboarding.savings.fund.nav.components.NavComponent.NavComponentType.ASSET;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPrices;
import ee.tuleva.onboarding.ledger.NavLedgerRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavComponentContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SecuritiesValueComponentTest {

  @Mock private NavLedgerRepository navLedgerRepository;
  @Mock private PositionPriceResolver positionPriceResolver;

  @InjectMocks private SecuritiesValueComponent component;

  private static final Instant CUTOFF = Instant.parse("2026-02-01T14:00:00Z");
  private static final Instant USUAL_PRICE_CUTOFF = Instant.parse("2026-02-01T14:05:00Z");

  @Test
  void calculate_multipliesUnitsByPricesAtCutoff() {
    LocalDate priceDate = LocalDate.of(2026, 2, 1);
    var context =
        NavComponentContext.builder()
            .fund(TKF100)
            .calculationDate(priceDate)
            .positionReportDate(LocalDate.of(2026, 1, 31))
            .priceDate(priceDate)
            .cutoff(CUTOFF)
            .priceMoment(USUAL_CUTOFF)
            .build();

    when(navLedgerRepository.getSecuritiesUnitBalancesAt(CUTOFF, TKF100))
        .thenReturn(
            Map.of(
                "IE00BFG1TM61", new BigDecimal("1000.00000"),
                "IE00BMDBMY19", new BigDecimal("500.00000")));

    when(positionPriceResolver.resolve("IE00BFG1TM61", priceDate, USUAL_PRICE_CUTOFF))
        .thenReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("33.875"))
                    .validationStatus(OK)
                    .priceDate(priceDate)
                    .build()));
    when(positionPriceResolver.resolve("IE00BMDBMY19", priceDate, USUAL_PRICE_CUTOFF))
        .thenReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("43.380"))
                    .validationStatus(OK)
                    .priceDate(priceDate)
                    .build()));

    BigDecimal result = component.calculate(context);

    assertThat(result).isEqualByComparingTo("55565.000");
  }

  @Test
  void aSlotsFundIsValuedFromThePricesCapturedAfterTheSlotsRefresh() {
    LocalDate priceDate = LocalDate.of(2026, 2, 1);
    Instant refreshFinished = Instant.parse("2026-02-01T14:00:10Z");
    var storedPrices = new StoredPrices(priceDate, List.of());
    var context =
        NavComponentContext.builder()
            .fund(TKF100)
            .calculationDate(priceDate)
            .positionReportDate(LocalDate.of(2026, 1, 31))
            .priceDate(priceDate)
            .cutoff(CUTOFF)
            .priceMoment(pricesStoredBy(refreshFinished, storedPrices))
            .build();
    var price =
        ResolvedPrice.builder()
            .usedPrice(new BigDecimal("33.875"))
            .validationStatus(OK)
            .priceDate(priceDate)
            .build();
    when(navLedgerRepository.getSecuritiesUnitBalancesAt(CUTOFF, TKF100))
        .thenReturn(Map.of("IE00BFG1TM61", new BigDecimal("1000.00000")));
    when(positionPriceResolver.resolve("IE00BFG1TM61", priceDate, refreshFinished, storedPrices))
        .thenReturn(Optional.of(price));

    BigDecimal result = component.calculate(context);

    assertThat(result).isEqualByComparingTo("33875.000");
    assertThat(context.getSecurityPrices()).isEqualTo(Map.of("IE00BFG1TM61", price));
  }

  @Test
  void calculate_returnsZeroWhenNoUnitBalances() {
    LocalDate priceDate = LocalDate.of(2026, 2, 1);
    var context =
        NavComponentContext.builder()
            .fund(TKF100)
            .calculationDate(priceDate)
            .positionReportDate(LocalDate.of(2026, 1, 31))
            .priceDate(priceDate)
            .cutoff(CUTOFF)
            .priceMoment(USUAL_CUTOFF)
            .build();

    when(navLedgerRepository.getSecuritiesUnitBalancesAt(CUTOFF, TKF100)).thenReturn(Map.of());

    BigDecimal result = component.calculate(context);

    assertThat(result).isEqualByComparingTo(ZERO);
  }

  @Test
  void calculate_skipsIsinsWithNoPriceData() {
    LocalDate priceDate = LocalDate.of(2026, 2, 1);
    var context =
        NavComponentContext.builder()
            .fund(TKF100)
            .calculationDate(priceDate)
            .positionReportDate(LocalDate.of(2026, 1, 31))
            .priceDate(priceDate)
            .cutoff(CUTOFF)
            .priceMoment(USUAL_CUTOFF)
            .build();

    when(navLedgerRepository.getSecuritiesUnitBalancesAt(CUTOFF, TKF100))
        .thenReturn(Map.of("IE00BFG1TM61", new BigDecimal("1000.00000")));

    when(positionPriceResolver.resolve("IE00BFG1TM61", priceDate, USUAL_PRICE_CUTOFF))
        .thenReturn(Optional.empty());

    BigDecimal result = component.calculate(context);

    assertThat(result).isEqualByComparingTo(ZERO);
  }

  @Test
  void getName_returnsSecurities() {
    assertThat(component.getName()).isEqualTo("securities");
  }

  @Test
  void getType_returnsAsset() {
    assertThat(component.getType()).isEqualTo(ASSET);
  }
}
