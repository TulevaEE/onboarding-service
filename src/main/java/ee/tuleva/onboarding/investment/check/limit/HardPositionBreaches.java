package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.HARD;
import static ee.tuleva.onboarding.investment.check.limit.CheckType.POSITION;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class HardPositionBreaches {

  private final LimitCheckEventRepository limitCheckEventRepository;

  public Optional<LocalDate> firstCheckDateOfTheCurrentRun(
      TulevaFund fund, String isin, LocalDate asOf) {
    return storedChecksFromTheLatestBack(fund, asOf)
        .takeWhile(check -> isOverItsHardLimit(check, isin))
        .map(LimitCheckEvent::getCheckDate)
        .reduce((later, earlier) -> earlier);
  }

  public boolean clearedInACheckBetween(
      TulevaFund fund, String isin, LocalDate from, LocalDate until) {
    return limitCheckEventRepository
        .findByFundAndCheckTypeAndCheckDateBetween(fund, POSITION, from, until)
        .stream()
        .anyMatch(check -> !isOverItsHardLimit(check, isin));
  }

  private Stream<LimitCheckEvent> storedChecksFromTheLatestBack(TulevaFund fund, LocalDate asOf) {
    return Stream.iterate(
            latestCheck(fund, asOf),
            Optional::isPresent,
            check -> check.flatMap(stored -> latestCheck(fund, stored.getCheckDate().minusDays(1))))
        .flatMap(Optional::stream);
  }

  private Optional<LimitCheckEvent> latestCheck(TulevaFund fund, LocalDate date) {
    return limitCheckEventRepository
        .findFirstByFundAndCheckTypeAndCheckDateLessThanEqualOrderByCheckDateDesc(
            fund, POSITION, date);
  }

  private static boolean isOverItsHardLimit(LimitCheckEvent check, String isin) {
    return check.getResult().get("breaches") instanceof List<?> positions
        && positions.stream()
            .filter(Map.class::isInstance)
            .map(position -> (Map<?, ?>) position)
            .anyMatch(
                position ->
                    isin.equals(position.get("isin"))
                        && HARD.name().equals(position.get("severity")));
  }
}
