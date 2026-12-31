package ee.tuleva.onboarding.taxwin;

import static ee.tuleva.onboarding.taxwin.TaxDataConsentStatus.APPROVED;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class TaxDataConsentConfirmationJob {

  private static final Duration CONFIRMATION_INTERVAL = Duration.ofDays(14);

  private final TaxDataConsentRepository consentRepository;
  private final TaxDataConsentService consentService;
  private final Clock clock;

  @Scheduled(cron = "0 0 2 * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "TaxDataConsentConfirmationJob_confirmConsents",
      lockAtMostFor = "6h",
      lockAtLeastFor = "1m")
  public void confirmConsents() {
    List<ConsentToConfirm> due =
        consentRepository.findAllByStatusAndConfirmedAtBefore(
            APPROVED, clock.instant().minus(CONFIRMATION_INTERVAL));
    long unconfirmed = due.stream().filter(consent -> !isConfirmed(consent)).count();
    if (unconfirmed > 0) {
      log.error(
          "Tax data consents could not be confirmed: unconfirmed={}, due={}",
          unconfirmed,
          due.size());
    }
  }

  private boolean isConfirmed(ConsentToConfirm consent) {
    try {
      consentService.confirm(consent);
      return true;
    } catch (RuntimeException e) {
      log.warn("Tax data consent could not be confirmed: id={}", consent.id(), e);
      return false;
    }
  }
}
