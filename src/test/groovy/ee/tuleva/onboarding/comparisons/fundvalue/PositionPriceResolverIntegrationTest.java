package ee.tuleva.onboarding.comparisons.fundvalue;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EODHD;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.NO_PRICE_DATA;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.comparisons.ComparisonsJpaTestConfiguration;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({ComparisonsJpaTestConfiguration.class, PositionPriceResolver.class})
class PositionPriceResolverIntegrationTest {

  private static final String EEUX_ISIN = "LU1291099718";
  private static final String EEUX_YAHOO_KEY = "EEUX.DE";
  private static final String EEUX_EODHD_KEY = "EEUX.XETRA";
  private static final LocalDate PRICE_DATE = LocalDate.of(2026, 9, 28);
  private static final Instant INDEXED_AT = Instant.parse("2026-09-29T04:00:20Z");
  private static final Instant PRICE_CUTOFF = Instant.parse("2026-09-29T08:05:00Z");

  @Autowired JdbcFundValueRepository fundValueRepository;
  @Autowired PositionPriceResolver positionPriceResolver;

  @Test
  void resolvesTheFeedsOwnCloseWhenAnotherProviderStoredALaterRowUnderTheYahooKey() {
    fundValueRepository.saveAll(
        List.of(
            new FundValue(
                EEUX_EODHD_KEY,
                PRICE_DATE.minusDays(3),
                new BigDecimal("18.002"),
                "EODHD",
                INDEXED_AT),
            new FundValue(
                EEUX_YAHOO_KEY,
                PRICE_DATE,
                new BigDecimal("18.054"),
                "PENSIONIKESKUS",
                INDEXED_AT)));

    var resolved = positionPriceResolver.resolve(EEUX_ISIN, PRICE_DATE, PRICE_CUTOFF);

    assertThat(resolved)
        .hasValue(
            ResolvedPrice.builder()
                .usedPrice(new BigDecimal("18.00200"))
                .priceSource(EODHD)
                .validationStatus(OK)
                .priceDate(PRICE_DATE.minusDays(3))
                .storageKey(EEUX_EODHD_KEY)
                .build());
  }

  @Test
  void resolvesNoPriceDataWhenTheOnlyRowUnderAFeedKeyWasStoredByAnotherProvider() {
    fundValueRepository.save(
        new FundValue(
            EEUX_YAHOO_KEY, PRICE_DATE, new BigDecimal("18.054"), "PENSIONIKESKUS", INDEXED_AT));

    var resolved = positionPriceResolver.resolve(EEUX_ISIN, PRICE_DATE, PRICE_CUTOFF);

    assertThat(resolved).hasValue(ResolvedPrice.builder().validationStatus(NO_PRICE_DATA).build());
  }

  @Test
  void resolvesNoPriceOfAnyAgeWhenTheOnlyRowUnderAFeedKeyWasStoredByAnotherProvider() {
    fundValueRepository.save(
        new FundValue(EEUX_YAHOO_KEY, PRICE_DATE, new BigDecimal("18.054"), "MANUAL", INDEXED_AT));

    var resolved = positionPriceResolver.resolveAnyAge(EEUX_ISIN, PRICE_DATE);

    assertThat(resolved).isEmpty();
  }
}
