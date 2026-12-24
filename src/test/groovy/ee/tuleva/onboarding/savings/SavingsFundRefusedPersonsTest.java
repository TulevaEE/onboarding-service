package ee.tuleva.onboarding.savings;

import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.fund.ShownOnboardingStatus;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SavingsFundRefusedPersonsTest {

  private static final PartyId PERSON_PARTY = new PartyId(PERSON, "38888888888");

  @Mock private ShownOnboardingStatus shownOnboardingStatus;
  @InjectMocks private SavingsFundRefusedPersons refusedPersons;

  @Test
  void aPersonShownAsRejectedHasBeenRefused() {
    given(shownOnboardingStatus.of(PERSON_PARTY)).willReturn(Optional.of(REJECTED));

    assertThat(refusedPersons.hasRefused("38888888888")).isTrue();
  }

  @Test
  void aPersonWhoHasNotAppliedHasNotBeenRefused() {
    given(shownOnboardingStatus.of(PERSON_PARTY)).willReturn(Optional.empty());

    assertThat(refusedPersons.hasRefused("38888888888")).isFalse();
  }
}
