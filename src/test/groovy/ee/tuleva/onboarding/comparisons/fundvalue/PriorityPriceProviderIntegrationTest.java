package ee.tuleva.onboarding.comparisons.fundvalue;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EODHD;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EURONEXT;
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
@Import(ComparisonsJpaTestConfiguration.class)
class PriorityPriceProviderIntegrationTest {

  private static final String WLSC_ISIN = "IE000QWCYQT0";
  private static final LocalDate PRICE_DATE = LocalDate.of(2026, 9, 28);
  private static final Instant INDEXED_AT = Instant.parse("2026-09-29T04:00:20Z");
  private static final Instant PRICE_CUTOFF = Instant.parse("2026-09-29T08:05:00Z");

  @Autowired JdbcFundValueRepository fundValueRepository;
  @Autowired PriorityPriceProvider priorityPriceProvider;

  @Test
  void prefersTheEuronextCloseToTheEodhdPriceOfTheSameDate() {
    fundValueRepository.saveAll(
        List.of(
            new FundValue(
                "WLSC.PA.EODHD", PRICE_DATE, new BigDecimal("5.081"), "EODHD", INDEXED_AT),
            new FundValue(
                WLSC_ISIN + ".XPAR", PRICE_DATE, new BigDecimal("5.080"), "EURONEXT", INDEXED_AT)));

    var resolved = priorityPriceProvider.resolve(WLSC_ISIN, PRICE_DATE, PRICE_CUTOFF);

    assertThat(resolved)
        .hasValueSatisfying(
            price -> {
              assertThat(price.source()).isEqualTo(EURONEXT);
              assertThat(price.fundValue().value()).isEqualByComparingTo("5.080");
              assertThat(price.fundValue().date()).isEqualTo(PRICE_DATE);
            });
  }

  @Test
  void usesTheEodhdCloseForTheDateWhenEuronextHasNoCloseForTheDateYet() {
    fundValueRepository.saveAll(
        List.of(
            new FundValue(
                WLSC_ISIN + ".XPAR",
                PRICE_DATE.minusDays(3),
                new BigDecimal("5.094"),
                "EURONEXT",
                INDEXED_AT),
            new FundValue(
                "WLSC.PA.EODHD", PRICE_DATE, new BigDecimal("5.080"), "EODHD", INDEXED_AT)));

    var resolved = priorityPriceProvider.resolve(WLSC_ISIN, PRICE_DATE, PRICE_CUTOFF);

    assertThat(resolved)
        .hasValueSatisfying(
            price -> {
              assertThat(price.source()).isEqualTo(EODHD);
              assertThat(price.fundValue().value()).isEqualByComparingTo("5.080");
              assertThat(price.fundValue().date()).isEqualTo(PRICE_DATE);
            });
  }
}
