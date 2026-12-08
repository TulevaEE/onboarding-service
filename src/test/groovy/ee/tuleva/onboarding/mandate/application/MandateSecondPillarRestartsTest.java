package ee.tuleva.onboarding.mandate.application;

import static ee.tuleva.onboarding.applicationtype.ApplicationType.EARLY_WITHDRAWAL;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.REJOIN;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.STOP_CONTRIBUTIONS;
import static ee.tuleva.onboarding.auth.PersonFixture.samplePerson;
import static ee.tuleva.onboarding.mandate.application.ApplicationStatus.COMPLETE;
import static ee.tuleva.onboarding.mandate.application.ApplicationStatus.FAILED;
import static ee.tuleva.onboarding.mandate.application.ApplicationStatus.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import ee.tuleva.onboarding.applicationtype.ApplicationType;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.mandate.MandateGateway;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MandateSecondPillarRestartsTest {

  private static final Instant WITHDRAWAL_FILED = Instant.parse("2021-02-01T10:00:00Z");
  private static final Instant REJOIN_FILED = Instant.parse("2026-11-02T10:00:00Z");

  @Mock private MandateGateway mandateGateway;
  @InjectMocks private MandateSecondPillarRestarts restarts;

  private final Person person = samplePerson();

  @Test
  void aRealizedRejoinAfterAFullWithdrawalIsARestart() {
    given(mandateGateway.getApplications(person))
        .willReturn(
            List.of(
                application(REJOIN, COMPLETE, Instant.parse("2015-11-20T10:00:00Z")),
                application(EARLY_WITHDRAWAL, COMPLETE, WITHDRAWAL_FILED),
                application(REJOIN, COMPLETE, REJOIN_FILED)));

    assertThat(restarts.afterFullWithdrawal(person)).contains(REJOIN_FILED);
  }

  @Test
  void aRealizedRejoinAfterOnlyStoppingContributionsIsNoRestart() {
    given(mandateGateway.getApplications(person))
        .willReturn(
            List.of(
                application(STOP_CONTRIBUTIONS, COMPLETE, WITHDRAWAL_FILED),
                application(REJOIN, COMPLETE, REJOIN_FILED)));

    assertThat(restarts.afterFullWithdrawal(person)).isEmpty();
  }

  @Test
  void aRejoinStillWaitingForContributionsToRestartOrCanceledIsNoRestart() {
    given(mandateGateway.getApplications(person))
        .willReturn(
            List.of(
                application(EARLY_WITHDRAWAL, COMPLETE, WITHDRAWAL_FILED),
                application(REJOIN, PENDING, REJOIN_FILED),
                application(REJOIN, FAILED, Instant.parse("2026-11-03T10:00:00Z"))));

    assertThat(restarts.afterFullWithdrawal(person)).isEmpty();
  }

  @Test
  void aWithdrawalAfterTheLastRealizedRejoinIsNoRestart() {
    given(mandateGateway.getApplications(person))
        .willReturn(
            List.of(
                application(REJOIN, COMPLETE, Instant.parse("2015-11-20T10:00:00Z")),
                application(EARLY_WITHDRAWAL, COMPLETE, WITHDRAWAL_FILED)));

    assertThat(restarts.afterFullWithdrawal(person)).isEmpty();
  }

  @Test
  void anUnreadableApplicationListIsNoRestart() {
    willThrow(new IllegalStateException()).given(mandateGateway).getApplications(person);

    assertThat(restarts.afterFullWithdrawal(person)).isEmpty();
  }

  private static ApplicationSnapshot application(
      ApplicationType type, ApplicationStatus status, Instant date) {
    return ApplicationSnapshot.builder().type(type).status(status).date(date).build();
  }
}
