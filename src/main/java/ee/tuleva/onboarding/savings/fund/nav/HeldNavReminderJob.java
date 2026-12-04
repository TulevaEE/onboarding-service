package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
public class HeldNavReminderJob {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final int HELD_NAV_REMINDER_WORKING_DAYS = 10;

  private final NavReportRepository navReportRepository;
  private final SavingsFundPublicNav savingsFundPublicNav;
  private final OperationsNotificationService notificationService;
  private final PublicHolidays publicHolidays;
  private final Clock clock;

  @Scheduled(cron = "0 30 9 * * MON-FRI", zone = "Europe/Tallinn")
  @SchedulerLock(name = "HeldNavReminder", lockAtMostFor = "5m", lockAtLeastFor = "1m")
  public void remindOfHeldNavs() {
    LocalDate today = LocalDate.now(clock.withZone(TALLINN));
    if (!publicHolidays.isWorkingDay(today)) {
      return;
    }
    List<UnsentNav> unsent =
        navReportRepository.findNavsSebDoesNotHaveBetween(
            firstNavDateReminded(today), publicHolidays.previousWorkingDay(today));
    if (unsent.isEmpty()) {
      return;
    }
    log.warn("NAV calculated on an earlier day but not sent to SEB: unsent={}", unsent);
    notificationService.sendMessage(
        NavReviewMessages.notSentToSebFromAnEarlierDay(unsent, this::whatItMeansForThePublicNav),
        SAVINGS);
  }

  private Optional<String> whatItMeansForThePublicNav(UnsentNav nav) {
    return navReportRepository
        .findLatestUnsentUnitsRow(nav.fundCode(), nav.navDate())
        .flatMap(
            units ->
                savingsFundPublicNav.whatAnUnsentNavMeansForThePublicNav(
                    TulevaFund.fromCode(nav.fundCode()),
                    nav.navDate(),
                    units.getMarketPrice(),
                    units.getMarketValue()));
  }

  private LocalDate firstNavDateReminded(LocalDate today) {
    return Stream.iterate(today, publicHolidays::previousWorkingDay)
        .skip(HELD_NAV_REMINDER_WORKING_DAYS)
        .findFirst()
        .orElseThrow();
  }
}
