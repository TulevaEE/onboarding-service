package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.JobRunSchedule.R16_FLOW_RECALC;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.VISIBLE;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.FitsTheBuffer;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.NotComparable;
import ee.tuleva.onboarding.investment.epis.R16BufferCover.OverTheBuffer;
import ee.tuleva.onboarding.investment.event.RunR16FlowRecalcRequested;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile({"production", "staging"})
@RequiredArgsConstructor
class R16FlowRecalcJob {

  private final Clock clock;
  private final PublicHolidays publicHolidays;
  private final R16StatusService statusService;
  private final R16BufferCheck bufferCheck;
  private final OperationsNotificationService notificationService;

  @Scheduled(cron = R16_FLOW_RECALC, zone = TIMEZONE)
  @SchedulerLock(name = "R16FlowRecalcJob", lockAtMostFor = "10m", lockAtLeastFor = "1m")
  public void run() {
    LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(TIMEZONE)));
    if (!publicHolidays.isWorkingDay(today)) {
      log.info("Skipping R16 flow recalculation on non-working day: today={}", today);
      return;
    }
    try {
      message(today).ifPresent(message -> notificationService.sendMessage(message, INVESTMENT));
    } catch (RuntimeException e) {
      log.error("R16 check failed: today={}", today, e);
      notificationService.sendMessage(
          header(today) + "\nR16 kontroll ebaõnnestus: vaata logi", INVESTMENT);
    }
  }

  private Optional<String> message(LocalDate today) {
    Optional<MissingThisMonthsR16> missing = statusService.missingThisMonthsR16();
    if (missing.isPresent()) {
      log.info("This month's R16 is missing: today={}, missing={}", today, missing.get());
      return Optional.of(missingMessage(today, missing.get()));
    }
    List<R16FundStatus> payoutsBeforeSellBy =
        statusService.status().stream()
            .filter(R16FlowRecalcJob::isPayoutBeforeTheSellByDate)
            .toList();
    if (payoutsBeforeSellBy.isEmpty()) {
      log.info("No R16 payout before its sell-by date to compare: today={}", today);
      return Optional.empty();
    }
    List<String> warnings =
        payoutsBeforeSellBy.stream().flatMap(status -> warning(status, today).stream()).toList();
    if (warnings.isEmpty()) {
      log.info(
          "Every R16 payout fits in the cash buffer: today={}, funds={}",
          today,
          payoutsBeforeSellBy.stream().map(status -> status.fund().getCode()).toList());
      return Optional.empty();
    }
    return Optional.of(header(today) + "\n" + String.join("\n", warnings));
  }

  private Optional<String> warning(R16FundStatus status, LocalDate today) {
    BigDecimal payout = requireNonNull(status.totalOutflowEur());
    String payoutText =
        "%s: väljamaks %s € (tähtaeg %s, müügi tähtaeg %s)"
            .formatted(
                status.fund().getCode(),
                WholeEuros.format(payout),
                status.paymentDeadline(),
                status.sellByDate());
    R16BufferCover cover;
    try {
      cover = bufferCheck.cover(status.fund(), payout, today);
    } catch (RuntimeException e) {
      log.error("R16 buffer check failed: fund={}, today={}", status.fund(), today, e);
      return Optional.of(
          "%s, puhvriga ei saa võrrelda: kontroll ebaõnnestus".formatted(payoutText));
    }
    return switch (cover) {
      case FitsTheBuffer() -> Optional.empty();
      case OverTheBuffer(var belowTheHardReserve, var buffer) ->
          Optional.of(
              "%s on %s € üle puhvri (%s)"
                  .formatted(payoutText, WholeEuros.format(belowTheHardReserve), room(buffer)));
      case NotComparable(var missing) ->
          Optional.of("%s, puhvriga ei saa võrrelda: %s".formatted(payoutText, missing.text()));
    };
  }

  private static boolean isPayoutBeforeTheSellByDate(R16FundStatus status) {
    BigDecimal payout = status.totalOutflowEur();
    return payout != null && payout.signum() > 0 && status.phase() == VISIBLE;
  }

  private static String room(R16BufferRoom buffer) {
    return buffer.reserveHard() == null
        ? "reserve_hard puudub"
        : "reserve_soft − reserve_hard %s €".formatted(WholeEuros.format(buffer.room()));
  }

  @EventListener(RunR16FlowRecalcRequested.class)
  void onR16FlowRecalcRequested() {
    run();
  }

  private static String missingMessage(LocalDate today, MissingThisMonthsR16 missing) {
    YearMonth newestLoaded = missing.newestLoaded();
    if (newestLoaded == null) {
      return "%s\nR16 %s puudub: lae R16 EPIS-ist".formatted(header(today), missing.paymentMonth());
    }
    return "%s\nR16 %s puudub (viimane %s): lae R16 EPIS-ist"
        .formatted(header(today), missing.paymentMonth(), newestLoaded);
  }

  private static String header(LocalDate today) {
    return "📤 R16 prognoositud pensionimaksed – %s".formatted(today);
  }
}
