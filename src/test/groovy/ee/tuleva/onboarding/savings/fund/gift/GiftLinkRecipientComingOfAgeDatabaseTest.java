package ee.tuleva.onboarding.savings.fund.gift;

import static ee.tuleva.onboarding.party.RepresentationType.GUARDIAN;
import static ee.tuleva.onboarding.party.RepresentationType.LEGAL_REPRESENTATIVE;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.party.ParentChildLink;
import ee.tuleva.onboarding.party.ParentChildLinkService;
import ee.tuleva.onboarding.party.RepresentationType;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.time.ClockHolder;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({GiftLinkService.class, ParentChildLinkService.class, ClockConfig.class})
class GiftLinkRecipientComingOfAgeDatabaseTest {

  private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
  private static final String PARENT = "38888888888";
  private static final String TURNS_EIGHTEEN_TODAY = "60811260006";
  private static final String TURNS_EIGHTEEN_TOMORROW = "60811270002";
  private static final String ADULT_UNDER_GUARDIANSHIP = "49001010002";

  @Autowired private GiftLinkService service;
  @Autowired private TestEntityManager entityManager;

  @BeforeEach
  void freezeClock() {
    ClockHolder.setClock(Clock.fixed(NOW, UTC));
  }

  @AfterEach
  void resetClock() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void aGiftLinkStopsTakingGiftsOnTheRecipientsEighteenthBirthday() {
    representation(TURNS_EIGHTEEN_TODAY, LEGAL_REPRESENTATIVE, TODAY);
    var link = persistedOpenLink(TURNS_EIGHTEEN_TODAY, "TURNSEIGHTEENTODAY");

    assertThatThrownBy(() -> service.findOpenLink(link.getToken()))
        .isInstanceOf(RecipientHasFullLegalCapacityException.class);
  }

  @Test
  void aGiftLinkStopsTakingGiftsAtMidnightInTallinnWhileItIsStillTheEveInUtc() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-11-25T22:30:00Z"), UTC));
    representation(TURNS_EIGHTEEN_TODAY, LEGAL_REPRESENTATIVE, TODAY);
    var link = persistedOpenLink(TURNS_EIGHTEEN_TODAY, "BIRTHDAYINTALLINN");

    assertThatThrownBy(() -> service.findOpenLink(link.getToken()))
        .isInstanceOf(RecipientHasFullLegalCapacityException.class);
  }

  @Test
  void aGiftLinkStillTakesGiftsOnTheDayBeforeTheEighteenthBirthday() {
    representation(TURNS_EIGHTEEN_TOMORROW, LEGAL_REPRESENTATIVE, TODAY.plusDays(1));
    var link = persistedOpenLink(TURNS_EIGHTEEN_TOMORROW, "TURNSEIGHTEENTOMORROW");

    assertThat(service.findOpenLink(link.getToken())).isEqualTo(link);
  }

  @Test
  void aGiftLinkKeepsTakingGiftsForAnAdultUnderGuardianship() {
    representation(ADULT_UNDER_GUARDIANSHIP, GUARDIAN, TODAY.plusYears(3));
    var link = persistedOpenLink(ADULT_UNDER_GUARDIANSHIP, "ADULTUNDERGUARDIANSHIP");

    assertThat(service.findOpenLink(link.getToken())).isEqualTo(link);
  }

  private void representation(
      String childPersonalCode, RepresentationType relationshipType, LocalDate validUntil) {
    entityManager.persistAndFlush(
        ParentChildLink.builder()
            .parentPersonalCode(PARENT)
            .childPersonalCode(childPersonalCode)
            .relationshipType(relationshipType)
            .validUntil(validUntil)
            .createdDate(NOW)
            .build());
  }

  private GiftLink persistedOpenLink(String recipientPersonalCode, String token) {
    return entityManager.persistAndFlush(
        GiftLink.builder()
            .token(token)
            .recipientPersonalCode(recipientPersonalCode)
            .openForRecipient(recipientPersonalCode)
            .createdByPersonalCode(PARENT)
            .createdAt(NOW)
            .build());
  }
}
