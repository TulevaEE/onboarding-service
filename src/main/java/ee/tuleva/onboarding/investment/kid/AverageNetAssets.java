package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class AverageNetAssets {

  private static final int SCALE = 8;

  private final FundNavQueryService fundNavQueryService;
  private final FundPositionRepository fundPositionRepository;
  private final FundValueProvider fundValueProvider;
  private final EstonianCalendar estonianCalendar;

  Optional<BigDecimal> overWorkingDays(TulevaFund fund, LocalDate from, LocalDate to) {
    var workingDays =
        from.datesUntil(to.plusDays(1)).filter(estonianCalendar::isBusinessDay).toList();
    if (workingDays.isEmpty()) {
      return Optional.empty();
    }
    var publishedNavDates =
        Set.copyOf(fundNavQueryService.findPublishedNavDatesBetween(fund.getCode(), from, to));
    Map<LocalDate, Optional<BigDecimal>> netAssetsByDay =
        workingDays.stream()
            .collect(
                toMap(
                    identity(),
                    day -> netAssetsOn(fund, day, publishedNavDates),
                    (first, second) -> first,
                    TreeMap::new));
    refuseDaysWithoutNetAssets(fund, netAssetsByDay);
    var total =
        netAssetsByDay.values().stream().map(Optional::orElseThrow).reduce(ZERO, BigDecimal::add);
    return Optional.of(total.divide(BigDecimal.valueOf(workingDays.size()), SCALE, HALF_UP));
  }

  private Optional<BigDecimal> netAssetsOn(
      TulevaFund fund, LocalDate day, Set<LocalDate> publishedNavDates) {
    return publishedNavDates.contains(day)
        ? Optional.of(publishedNetAssetsOn(fund, day))
        : unitsOutstandingTimesTheNavPerUnit(fund, day);
  }

  private BigDecimal publishedNetAssetsOn(TulevaFund fund, LocalDate navDate) {
    var netAssets = fundNavQueryService.findAum(fund.getCode(), navDate);
    if (netAssets.signum() <= 0) {
      throw new KidCalculationRefusedException(
          "Published NAV without net assets: fund=%s, navDate=%s, netAssets=%s"
              .formatted(fund, navDate, netAssets));
    }
    return netAssets;
  }

  private Optional<BigDecimal> unitsOutstandingTimesTheNavPerUnit(TulevaFund fund, LocalDate day) {
    var unitsOutstanding =
        fundPositionRepository.findByNavDateAndFundAndAccountType(day, fund, UNITS).stream()
            .map(FundPosition::getQuantity)
            .filter(Objects::nonNull)
            .reduce(BigDecimal::add);
    var navPerUnit = fundValueProvider.getValueForDate(fund.getIsin(), day).map(FundValue::value);
    return unitsOutstanding
        .flatMap(units -> navPerUnit.map(units::multiply))
        .filter(netAssets -> netAssets.signum() > 0);
  }

  private static void refuseDaysWithoutNetAssets(
      TulevaFund fund, Map<LocalDate, Optional<BigDecimal>> netAssetsByDay) {
    var daysWithoutNetAssets =
        netAssetsByDay.entrySet().stream()
            .filter(day -> day.getValue().isEmpty())
            .map(Map.Entry::getKey)
            .toList();
    if (!daysWithoutNetAssets.isEmpty()) {
      throw new KidCalculationRefusedException(
          ("Working days without net assets, neither a published NAV nor units outstanding times"
                  + " the NAV per unit: fund=%s, days=%s")
              .formatted(fund, daysWithoutNetAssets));
    }
  }
}
