package ee.tuleva.onboarding.nudge;

import static ee.tuleva.onboarding.nudge.ActingFor.SELF;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OfflineNudgeInputs {

  private final PensionRegistry pensionRegistry;
  private final KnownLookups lookups;
  private final PaymentRateSeasons paymentRateSeasons;
  private final SecondPillarRejoinWindows secondPillarRejoinWindows;

  NudgeInputs assemble(OfflineSaver saver, NudgeContext context) {
    Optional<PensionRegistrySnapshot> snapshot = pensionRegistry.snapshotFor(saver.personalCode());
    PensionRegistrySnapshot registry = snapshot.orElse(PensionRegistrySnapshot.UNKNOWN_PERSON);
    boolean thirdPillarActive = registry.thirdPillarActive() || context.impliesThirdPillar();
    NudgeAccount self = saver.account();
    Known savingsFundRecurring = lookups.savingsFundRecurring(self);
    Known savingsFundSaver = lookups.savesFor(self);
    return NudgeInputs.builder()
        .actingFor(SELF)
        .adult(saver.adult())
        .reachedRetirementAge(saver.reachedRetirementAge())
        .member(saver.member())
        .secondPillarActive(registry.secondPillarActive())
        .thirdPillarActive(thirdPillarActive)
        .secondPillarPartiallyConverted(registry.secondPillarAtTuleva())
        .secondPillarFullyConverted(registry.secondPillarAtTuleva())
        .secondPillarFee(null)
        .thirdPillarPartiallyConverted(true)
        .thirdPillarFullyConverted(true)
        .thirdPillarFee(null)
        .canIncreasePaymentRate(registry.canIncreasePaymentRate())
        .pendingSecondPillarTransfer(false)
        .pendingSecondPillarWithdrawal(false)
        .pendingSecondPillarRejoin(false)
        .leftSecondPillar(
            snapshot.map(found -> Known.of(found.leftSecondPillar())).orElse(Known.UNKNOWN))
        .mayRejoinSecondPillar(Known.UNKNOWN)
        .thirdPillarRecurring(
            thirdPillarActive ? lookups.thirdPillarRecurring(saver.personalCode()) : Known.NO)
        .savingsFundRecurring(savingsFundRecurring)
        .savesInSavingsFund(
            lookups.savesForAnyRepresentedParty(saver.personalCode(), savingsFundSaver))
        .savingsFundSaver(savingsFundSaver)
        .refusedByTheSavingsFund(lookups.refusedByTheSavingsFund(saver.personalCode()))
        .taxHeadroom(Known.UNKNOWN)
        .feeComparison(null)
        .savingsFundFeePercent(lookups.savingsFundFeePercent())
        .paymentRateSeason(paymentRateSeasons.current())
        .secondPillarRejoinWindow(secondPillarRejoinWindows.current())
        .build();
  }
}
