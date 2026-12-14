package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.party.PartyId.Type.LEGAL_ENTITY;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.party.ParentChildLinkService;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.party.RecordedGuardianCitizenship;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RefusedGuardiansTest {

  private static final String GUARDIAN = "38812121215";
  private static final String CHILD = "61506150006";

  @Mock private ParentChildLinkService parentChildLinkService;
  @Mock private SavingsFundOnboardingService savingsFundOnboardingService;
  @Mock private RecordedGuardianCitizenship recordedGuardianCitizenship;
  @InjectMocks private RefusedGuardians refusedGuardians;

  @Test
  void aNonEeaCitizenWhoseChildWasRejectedIsRefusedToo() {
    givenChildWithStatus(REJECTED);
    given(recordedGuardianCitizenship.find(GUARDIAN, CHILD)).willReturn(Optional.of("RU"));

    assertThat(refusedGuardians.include(new PartyId(PERSON, GUARDIAN))).isTrue();
  }

  @Test
  void anEeaCitizenWhoseChildWasRejectedMayStillApplyForThemselves() {
    givenChildWithStatus(REJECTED);
    given(recordedGuardianCitizenship.find(GUARDIAN, CHILD)).willReturn(Optional.of("EE"));

    assertThat(refusedGuardians.include(new PartyId(PERSON, GUARDIAN))).isFalse();
  }

  @Test
  void anUnrecordedCitizenshipRefusesNobody() {
    givenChildWithStatus(REJECTED);
    given(recordedGuardianCitizenship.find(GUARDIAN, CHILD)).willReturn(Optional.empty());

    assertThat(refusedGuardians.include(new PartyId(PERSON, GUARDIAN))).isFalse();
  }

  @ParameterizedTest
  @EnumSource(
      value = SavingsFundOnboardingStatus.class,
      names = {"COMPLETED", "PENDING", "ON_HOLD"})
  void aChildWhoWasNotRejectedRefusesNobody(SavingsFundOnboardingStatus childStatus) {
    givenChildWithStatus(childStatus);

    assertThat(refusedGuardians.include(new PartyId(PERSON, GUARDIAN))).isFalse();
    verifyNoInteractions(recordedGuardianCitizenship);
  }

  @Test
  void aCompanyIsNobodysGuardian() {
    assertThat(refusedGuardians.include(new PartyId(LEGAL_ENTITY, "12345678"))).isFalse();
    verifyNoInteractions(parentChildLinkService);
  }

  private void givenChildWithStatus(SavingsFundOnboardingStatus status) {
    given(parentChildLinkService.findActivelyRepresentedChildren(GUARDIAN))
        .willReturn(Map.of(CHILD, UUID.fromString("55555555-5555-5555-5555-555555555555")));
    given(savingsFundOnboardingService.getOnboardingStatus(new PartyId(PERSON, CHILD)))
        .willReturn(status);
  }
}
