package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.BLACKROCK;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.DEUTSCHE_BOERSE;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.MORNINGSTAR;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ArrivalPricesTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 3, 2);
  private static final String ETF_ISIN = "IE000F60HVH9";
  private static final String FUND_ISIN = "IE00BFG1TM61";

  @Mock private PositionPriceResolver priceResolver;
  @InjectMocks private ArrivalPrices arrivalPrices;

  @Test
  void anEtfIsPricedAtTheCloseOfItsExchange() {
    given(priceResolver.resolve(ETF_ISIN, TRADE_DATE))
        .willReturn(Optional.of(priced(DEUTSCHE_BOERSE, TRADE_DATE)));

    assertThat(arrivalPrices.on(ETF_ISIN, ETF, TRADE_DATE)).contains(new BigDecimal("10.00"));
  }

  @Test
  void anEtfWhosePriceOfTheDayIsANavHasNoArrivalPrice() {
    given(priceResolver.resolve(ETF_ISIN, TRADE_DATE))
        .willReturn(Optional.of(priced(MORNINGSTAR, TRADE_DATE)));

    assertThat(arrivalPrices.on(ETF_ISIN, ETF, TRADE_DATE)).isEmpty();
  }

  @Test
  void aFundIsPricedAtItsNav() {
    given(priceResolver.resolve(FUND_ISIN, TRADE_DATE))
        .willReturn(Optional.of(priced(BLACKROCK, TRADE_DATE)));

    assertThat(arrivalPrices.on(FUND_ISIN, FUND, TRADE_DATE)).contains(new BigDecimal("10.00"));
  }

  @Test
  void anEarlierDaysPriceIsNoArrivalPrice() {
    given(priceResolver.resolve(ETF_ISIN, TRADE_DATE))
        .willReturn(Optional.of(priced(DEUTSCHE_BOERSE, TRADE_DATE.minusDays(3))));

    assertThat(arrivalPrices.on(ETF_ISIN, ETF, TRADE_DATE)).isEmpty();
  }

  private static ResolvedPrice priced(PriceSource source, LocalDate priceDate) {
    return ResolvedPrice.builder()
        .usedPrice(new BigDecimal("10.00"))
        .priceSource(source)
        .validationStatus(OK)
        .priceDate(priceDate)
        .storageKey("key")
        .build();
  }
}
