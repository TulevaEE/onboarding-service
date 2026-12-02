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

  private static final int DAYS_A_FIXING_STANDS_IN_FOR_A_DAY_WITHOUT_ONE = 4;

  private final FundValueProvider fundValueProvider;

  public Optional<BigDecimal> usdPerEurOn(LocalDate date) {
    return fundValueProvider
        .getLatestValue(EUR_USD_KEY, date)
        .filter(rate -> rate.date().equals(date) || standsInForADayWithoutAFixing(rate, date))
        .map(FundValue::value);
  }

  private boolean standsInForADayWithoutAFixing(FundValue rate, LocalDate date) {
    return !rate.date().isBefore(date.minusDays(DAYS_A_FIXING_STANDS_IN_FOR_A_DAY_WITHOUT_ONE))
        && aLaterFixingShowsTheDayHadNone(date);
  }

  private boolean aLaterFixingShowsTheDayHadNone(LocalDate date) {
    return !fundValueProvider
        .findValuesBetweenDates(
            EUR_USD_KEY,
            date.plusDays(1),
            date.plusDays(DAYS_A_FIXING_STANDS_IN_FOR_A_DAY_WITHOUT_ONE))
        .isEmpty();
  }
}
