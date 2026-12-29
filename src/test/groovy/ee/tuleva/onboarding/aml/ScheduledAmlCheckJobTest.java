package ee.tuleva.onboarding.aml;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ScheduledAmlCheckJobTest {

  @Mock private AmlBatchScreener amlBatchScreener;

  @InjectMocks private ScheduledAmlCheckJob scheduledAmlCheckJob;

  @Test
  void run_shouldExecuteAmlChecksOnThirdPillarCustomers() {
    // when
    scheduledAmlCheckJob.run();

    // then
    verify(amlBatchScreener, times(1)).runAmlChecksOnThirdPillarCustomers();
  }

  @Test
  void run_shouldExecuteAmlChecksOnSavingsFundCustomers() {
    // when
    scheduledAmlCheckJob.run();

    // then
    verify(amlBatchScreener, times(1)).runAmlChecksOnSavingsFundCustomers();
  }

  @Test
  void run_screensTheThirdPillarGuardiansLastSoTheirFailureStopsNoOtherPopulation() {
    scheduledAmlCheckJob.run();

    var inOrder = inOrder(amlBatchScreener);
    inOrder.verify(amlBatchScreener).runAmlChecksOnThirdPillarCustomers();
    inOrder.verify(amlBatchScreener).runAmlChecksOnSavingsFundCustomers();
    inOrder.verify(amlBatchScreener).runAmlChecksOnRemainingThirdPillarGuardians();
    inOrder.verifyNoMoreInteractions();
  }

  @Test
  void run_screensTheThirdPillarGuardiansEvenWhenTheSavingsFundsScreeningFails() {
    willThrow(new IllegalStateException())
        .given(amlBatchScreener)
        .runAmlChecksOnSavingsFundCustomers();

    assertThatThrownBy(() -> scheduledAmlCheckJob.run()).isInstanceOf(IllegalStateException.class);

    verify(amlBatchScreener).runAmlChecksOnRemainingThirdPillarGuardians();
  }

  @Test
  void screenThirdPillarHoldersWithoutRecentScreening_screensThem() {
    scheduledAmlCheckJob.screenThirdPillarHoldersWithoutRecentScreening();

    verify(amlBatchScreener).runAmlChecksOnThirdPillarHoldersWithoutRecentScreening();
    verifyNoMoreInteractions(amlBatchScreener);
  }
}
