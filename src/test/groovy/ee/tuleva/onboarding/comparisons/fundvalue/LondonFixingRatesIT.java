package ee.tuleva.onboarding.comparisons.fundvalue;

import static ee.tuleva.onboarding.comparisons.fundvalue.FundValueFixture.aFundValue;
import static ee.tuleva.onboarding.comparisons.fundvalue.LondonFixingRates.EUR_USD_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.time.ClockConfig;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({JdbcFundValueRepository.class, ClockConfig.class, LondonFixingRates.class})
class LondonFixingRatesIT {

  private static final LocalDate CHRISTMAS_DAY = LocalDate.of(2031, 12, 25);

  @Autowired JdbcFundValueRepository repository;
  @Autowired LondonFixingRates londonFixingRates;

  @Test
  void aDayWithoutAFixingTakesTheDayBeforesOnceAFixingFourDaysLaterIsStored() {
    repository.saveAll(
        List.of(
            aFundValue(EUR_USD_KEY, CHRISTMAS_DAY.minusDays(1), new BigDecimal("1.17200")),
            aFundValue(EUR_USD_KEY, CHRISTMAS_DAY.plusDays(4), new BigDecimal("1.17400"))));

    assertThat(londonFixingRates.usdPerEurOn(CHRISTMAS_DAY)).contains(new BigDecimal("1.17200"));
  }

  @Test
  void aFixingFiveDaysLaterDoesNotShowTheDayHadNone() {
    repository.saveAll(
        List.of(
            aFundValue(EUR_USD_KEY, CHRISTMAS_DAY.minusDays(1), new BigDecimal("1.17200")),
            aFundValue(EUR_USD_KEY, CHRISTMAS_DAY.plusDays(5), new BigDecimal("1.17400"))));

    assertThat(londonFixingRates.usdPerEurOn(CHRISTMAS_DAY)).isEmpty();
  }

  @Test
  void theNewestDayWithoutItsFixingHasNoRateRatherThanTheDayBefores() {
    repository.saveAll(
        List.of(aFundValue(EUR_USD_KEY, CHRISTMAS_DAY.minusDays(1), new BigDecimal("1.17200"))));

    assertThat(londonFixingRates.usdPerEurOn(CHRISTMAS_DAY)).isEmpty();
  }
}
