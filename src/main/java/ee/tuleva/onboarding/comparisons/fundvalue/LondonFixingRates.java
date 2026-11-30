package ee.tuleva.onboarding.comparisons.fundvalue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class LondonFixingRates {

  public static final String EUR_USD_KEY = "EURUSD.LONDON_1600";

  private final FundValueProvider fundValueProvider;

  public Optional<BigDecimal> usdPerEurOn(LocalDate date) {
    return fundValueProvider.getValueForDate(EUR_USD_KEY, date).map(FundValue::value);
  }
}
