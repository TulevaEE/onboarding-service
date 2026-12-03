package ee.tuleva.onboarding.comparisons.fundvalue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EcbReferenceRates {

  public static final String EUR_USD_KEY = "EURUSD.ECB";

  private static final int DAYS_A_RATE_STANDS_IN_FOR_A_DAY_WITHOUT_ONE = 4;

  private final FundValueProvider fundValueProvider;

  public Optional<BigDecimal> usdPerEurOn(LocalDate date) {
    return fundValueProvider
        .getLatestValue(EUR_USD_KEY, date)
        .filter(rate -> rate.date().equals(date) || standsInForADayWithoutARate(rate, date))
        .map(FundValue::value);
  }

  private boolean standsInForADayWithoutARate(FundValue rate, LocalDate date) {
    return !rate.date().isBefore(date.minusDays(DAYS_A_RATE_STANDS_IN_FOR_A_DAY_WITHOUT_ONE))
        && aLaterRateShowsTheDayHadNone(date);
  }

  private boolean aLaterRateShowsTheDayHadNone(LocalDate date) {
    return !fundValueProvider
        .findValuesBetweenDates(
            EUR_USD_KEY,
            date.plusDays(1),
            date.plusDays(DAYS_A_RATE_STANDS_IN_FOR_A_DAY_WITHOUT_ONE))
        .isEmpty();
  }
}
