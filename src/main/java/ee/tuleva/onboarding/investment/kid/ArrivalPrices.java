package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.DEUTSCHE_BOERSE;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EODHD;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EURONEXT;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ArrivalPrices {

  private static final Set<PriceSource> ANNEX_VI_P18_EXCHANGE_CLOSES =
      Set.of(EURONEXT, DEUTSCHE_BOERSE, EODHD);

  private final PositionPriceResolver priceResolver;

  Optional<BigDecimal> on(String isin, InstrumentType instrumentType, LocalDate priceDate) {
    return priceResolver
        .resolve(isin, priceDate)
        .filter(price -> price.validationStatus() == OK && priceDate.equals(price.priceDate()))
        .filter(price -> instrumentType != ETF || isTheCloseOfAnExchange(price))
        .map(ResolvedPrice::usedPrice);
  }

  private static boolean isTheCloseOfAnExchange(ResolvedPrice price) {
    return ANNEX_VI_P18_EXCHANGE_CLOSES.contains(price.priceSource());
  }
}
