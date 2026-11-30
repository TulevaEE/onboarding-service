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

  private static final int FIXING_AT_MOST_DAYS_BEFORE_THE_DAY = 4;

  private final FundValueProvider fundValueProvider;

  public Optional<BigDecimal> usdPerEurOn(LocalDate date) {
    return fundValueProvider
        .getLatestValue(EUR_USD_KEY, date)
        .filter(rate -> !rate.date().isBefore(date.minusDays(FIXING_AT_MOST_DAYS_BEFORE_THE_DAY)))
        .map(FundValue::value);
  }
}
