package ee.tuleva.onboarding.user;

import java.time.LocalDate;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public record SecondPillarContributionStatus(
    boolean contributing, @Nullable LocalDate restartDate, @Nullable LocalDate rejoinPossibleFrom) {

  public boolean contributionsStopped() {
    return !contributing && restartDate == null;
  }

  public Optional<LocalDate> rejoinPossibleAfter(LocalDate day) {
    return Optional.ofNullable(rejoinPossibleFrom).filter(date -> date.isAfter(day));
  }

  boolean mayRejoinOn(LocalDate day) {
    return contributionsStopped() && rejoinPossibleFrom != null && !rejoinPossibleFrom.isAfter(day);
  }
}
