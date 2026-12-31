package ee.tuleva.onboarding.taxwin;

import static ee.tuleva.onboarding.taxwin.TaxDataConsentStatus.APPROVED;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TaxDataConsentConfirmationJobTest {

  private static final Instant NOW = Instant.parse("2026-11-18T01:00:00Z");

  @Mock private TaxDataConsentRepository repository;
  @Mock private TaxDataConsentService consentService;

  @Test
  void oneConsentThatCannotBeConfirmedDoesNotHoldUpTheOthers() {
    var failing = new ConsentToConfirm(1L, 10L);
    var next = new ConsentToConfirm(2L, 20L);
    given(repository.findAllByStatusAndConfirmedAtBefore(APPROVED, NOW.minus(Duration.ofDays(14))))
        .willReturn(List.of(failing, next));
    willThrow(new ConsentServiceUnavailableException("down"))
        .given(consentService)
        .confirm(failing);

    new TaxDataConsentConfirmationJob(
            repository, consentService, Clock.fixed(NOW, ZoneId.of("Europe/Tallinn")))
        .confirmConsents();

    then(consentService).should().confirm(next);
  }
}
