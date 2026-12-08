package ee.tuleva.onboarding.account;

import static ee.tuleva.onboarding.auth.PersonFixture.samplePerson;
import static ee.tuleva.onboarding.epis.ContactDetailsFixture.contactDetailsFixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.epis.EpisService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EpisThirdPillarFirstAcquisitionsTest {

  @Mock private EpisService episService;
  @InjectMocks private EpisThirdPillarFirstAcquisitions firstAcquisitions;

  private final Person person = samplePerson();

  @Test
  void theRegistryFirstPaymentDateIsTheThirdPillarFirstAcquisition() {
    var firstPayment = Instant.parse("2024-02-05T00:00:00Z");
    var contactDetails = contactDetailsFixture();
    contactDetails.setThirdPillarInitDate(firstPayment);
    given(episService.getContactDetails(person)).willReturn(contactDetails);

    assertThat(firstAcquisitions.of(person)).contains(firstPayment);
  }

  @Test
  void aPersonWhoNeverBoughtThirdPillarUnitsHasNoFirstAcquisition() {
    var contactDetails = contactDetailsFixture();
    contactDetails.setThirdPillarInitDate(null);
    given(episService.getContactDetails(person)).willReturn(contactDetails);

    assertThat(firstAcquisitions.of(person)).isEmpty();
  }

  @Test
  void anUnreadableRegistryRecordIsNoFirstAcquisition() {
    willThrow(new IllegalStateException()).given(episService).getContactDetails(person);

    assertThat(firstAcquisitions.of(person)).isEmpty();
  }
}
