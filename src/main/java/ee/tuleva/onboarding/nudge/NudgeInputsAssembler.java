package ee.tuleva.onboarding.nudge;

import static ee.tuleva.onboarding.pillar.Pillar.SECOND;

import ee.tuleva.onboarding.conversion.ConversionResponse;
import ee.tuleva.onboarding.conversion.PendingMandateApplications;
import ee.tuleva.onboarding.conversion.UserConversionService;
import ee.tuleva.onboarding.paymentrate.PaymentRates;
import ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService;
import ee.tuleva.onboarding.user.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
class NudgeInputsAssembler {

  private final PillarStatus pillarStatus;
  private final UserConversionService conversionService;
  private final PendingMandateApplications pendingApplications;
  private final SecondPillarPaymentRateService paymentRateService;
  private final FeeComparisonCalculator feeComparisonCalculator;
  private final KnownLookups lookups;
  private final PaymentRateSeasons paymentRateSeasons;
  private final SecondPillarRejoinWindows secondPillarRejoinWindows;

  NudgeInputs assemble(User user, NudgeAccount actingParty, NudgeContext context) {
    PillarActivity pillars = pillarStatus.of(user);
    ConversionResponse conversion = conversionService.getConversion(user);
    PaymentRates paymentRates = paymentRateService.getPaymentRates(user);
    Known savingsFundRecurring = lookups.savingsFundRecurring(actingParty);
    Known savingsFundSaver =
        context.impliesSavingsFundSaver() ? Known.YES : lookups.savesFor(actingParty);
    Known savesInSavingsFund =
        savingsFundSaver.isYes()
            ? Known.YES
            : lookups.savesForAnyRepresentedParty(
                user.getPersonalCode(), lookups.savesFor(NudgeAccount.self(user)));
    return NudgeInputs.builder()
        .actingFor(actingParty.actingFor(user))
        .adult(user.getAge() >= 18)
        .reachedRetirementAge(user.hasReachedRetirementAge())
        .member(user.isMember())
        .secondPillarActive(pillars.secondPillarActive())
        .thirdPillarActive(pillars.thirdPillarActive())
        .secondPillarPartiallyConverted(conversion.isSecondPillarPartiallyConverted())
        .secondPillarFullyConverted(conversion.isSecondPillarFullyConverted())
        .secondPillarFee(conversion.getSecondPillarWeightedAverageFee())
        .thirdPillarPartiallyConverted(conversion.isThirdPillarPartiallyConverted())
        .thirdPillarFullyConverted(conversion.isThirdPillarFullyConverted())
        .thirdPillarFee(conversion.getThirdPillarWeightedAverageFee())
        .canIncreasePaymentRate(paymentRates.canIncrease())
        .pendingPaymentRateRaise(paymentRates.hasPendingRaise())
        .pendingSecondPillarTransfer(
            !pendingApplications.getPendingExchanges(SECOND, user).isEmpty())
        .pendingSecondPillarWithdrawal(pendingApplications.hasPendingWithdrawals(user, SECOND))
        .pendingSecondPillarRejoin(pendingApplications.hasPendingRejoin(user))
        .leftSecondPillar(leftOrInactiveSecondPillar(user, pillars))
        .mayRejoinSecondPillar(lookups.mayRejoinSecondPillar(user))
        .thirdPillarRecurring(
            pillars.thirdPillarActive()
                ? lookups.thirdPillarRecurring(user.getPersonalCode())
                : Known.NO)
        .savingsFundRecurring(savingsFundRecurring)
        .savesInSavingsFund(savesInSavingsFund)
        .savingsFundSaver(savingsFundSaver)
        .refusedByTheSavingsFund(lookups.refusedByTheSavingsFund(user.getPersonalCode()))
        .taxHeadroom(pillars.thirdPillarActive() ? lookups.taxHeadroom(user) : Known.NO)
        .feeComparison(feeComparison(user, conversion))
        .savingsFundFeePercent(lookups.savingsFundFeePercent())
        .paymentRateSeason(paymentRateSeasons.current())
        .secondPillarRejoinWindow(secondPillarRejoinWindows.current())
        .build();
  }

  private Known leftOrInactiveSecondPillar(User user, PillarActivity pillars) {
    if (pillars.hasInactiveSecondPillar()) {
      log.info(
          "Second pillar joined but not active, not inviting to open one: userId={}", user.getId());
      return Known.YES;
    }
    return lookups
        .leftSecondPillar(user.getPersonalCode())
        .or(lookups.completedEarlyWithdrawal(user));
  }

  private @Nullable FeeComparison feeComparison(User user, ConversionResponse conversion) {
    try {
      return feeComparisonCalculator
          .forSecondPillar(user, conversion.getSecondPillarWeightedAverageFee())
          .orElse(null);
    } catch (RuntimeException e) {
      log.warn("Nudge input unavailable, skipping the fee comparison: userId={}", user.getId(), e);
      return null;
    }
  }
}
