package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Onboarding.INCOMPLETE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.CLEAR;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.FREEZE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.HOLD_PAYOUT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.RETRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk.DECIDED_BEFORE_PEP_HIT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk.HIGH;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Screening.FAILED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Screening.SANCTION_HIT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Screening.UNAVAILABLE;
import static java.util.stream.Collectors.toCollection;

import ee.tuleva.onboarding.aml.ScreeningOutcome;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class RedemptionVerdict {

  public enum Outcome {
    RETRY,
    FREEZE,
    HOLD_PAYOUT,
    CLEAR
  }

  public enum Screening {
    CLEAR,
    PEP_HIT,
    SANCTION_HIT,
    UNAVAILABLE,
    FAILED,
    NOT_REPEATED;

    static Screening of(ScreeningOutcome outcome) {
      return switch (outcome) {
        case CLEAR -> CLEAR;
        case PEP_HIT -> PEP_HIT;
        case SANCTION_HIT -> SANCTION_HIT;
        case UNAVAILABLE -> UNAVAILABLE;
      };
    }

    boolean freezesTheOrder() {
      return this == SANCTION_HIT;
    }

    boolean leavesTheRiskLevelUnasked() {
      return this == UNAVAILABLE || freezesTheOrder();
    }
  }

  public enum Risk {
    HIGH,
    NOT_HIGH,
    DECIDED_BEFORE_PEP_HIT,
    UNAVAILABLE,
    NOT_ASKED
  }

  public enum Onboarding {
    COMPLETED,
    INCOMPLETE,
    NOT_CHECKED
  }

  public enum TakeoverSignal {
    LARGE_PAYOUT,
    NEW_IBAN,
    CONTACT_CHANGED
  }

  public enum CountryFinding {
    REQUESTED_FROM_ANOTHER_COUNTRY(RedemptionHoldReason.REQUEST_FROM_ANOTHER_COUNTRY),
    REQUEST_COUNTRY_UNKNOWN(RedemptionHoldReason.REQUEST_COUNTRY_UNKNOWN),
    RESIDENCE_UNKNOWN(RedemptionHoldReason.RESIDENCE_COUNTRY_UNKNOWN),
    RESIDENCE_RECENTLY_CHANGED(RedemptionHoldReason.RESIDENCE_RECENTLY_CHANGED);

    private final RedemptionHoldReason holdReason;

    CountryFinding(RedemptionHoldReason holdReason) {
      this.holdReason = holdReason;
    }
  }

  public record Evidence(
      Screening screening,
      Risk risk,
      Onboarding onboarding,
      Set<TakeoverSignal> takeoverSignals,
      Set<CountryFinding> countryFindings) {

    public Evidence {
      takeoverSignals = Set.copyOf(takeoverSignals);
      countryFindings = Set.copyOf(countryFindings);
    }
  }

  private static final Map<RedemptionHoldReason, Predicate<Evidence>> HOLD_REASONS =
      new EnumMap<>(
          Map.of(
              RedemptionHoldReason.SCREENING_UNAVAILABLE, RedemptionVerdict::screeningUnavailable,
              RedemptionHoldReason.PEP, RedemptionVerdict::riskDecidedBeforePepHit,
              RedemptionHoldReason.KYB_SCREENING_FAILED, RedemptionVerdict::kybScreeningFailed,
              RedemptionHoldReason.ONBOARDING_INCOMPLETE, RedemptionVerdict::onboardingIncomplete,
              RedemptionHoldReason.HIGH_RISK, RedemptionVerdict::highRisk,
              RedemptionHoldReason.RISK_LEVEL_UNAVAILABLE,
                  RedemptionVerdict::riskLevelUnavailable));

  private RedemptionVerdict() {}

  public static Outcome outcome(Evidence evidence, int signalsThatHold) {
    if (screeningUnavailable(evidence)) {
      return RETRY;
    }
    if (evidence.screening().freezesTheOrder()) {
      return FREEZE;
    }
    if (riskLevelNotYetUsable(evidence)
        && !kybScreeningFailed(evidence)
        && !onboardingIncomplete(evidence)) {
      return RETRY;
    }
    return anyHoldReason(evidence, signalsThatHold) ? HOLD_PAYOUT : CLEAR;
  }

  public static Set<RedemptionHoldReason> holdReasons(Evidence evidence, int signalsThatHold) {
    Set<RedemptionHoldReason> reasons =
        Stream.concat(
                HOLD_REASONS.entrySet().stream()
                    .filter(reason -> reason.getValue().test(evidence))
                    .map(Map.Entry::getKey),
                evidence.countryFindings().stream().map(finding -> finding.holdReason))
            .collect(toCollection(() -> EnumSet.noneOf(RedemptionHoldReason.class)));
    if (accountTakeoverSuspected(evidence, signalsThatHold)) {
      reasons.add(RedemptionHoldReason.ACCOUNT_TAKEOVER_SIGNALS);
    }
    return reasons;
  }

  private static boolean anyHoldReason(Evidence evidence, int signalsThatHold) {
    return kybScreeningFailed(evidence)
        || onboardingIncomplete(evidence)
        || highRisk(evidence)
        || riskLevelNotYetUsable(evidence)
        || accountTakeoverSuspected(evidence, signalsThatHold)
        || !evidence.countryFindings().isEmpty();
  }

  private static boolean screeningUnavailable(Evidence evidence) {
    return evidence.screening() == UNAVAILABLE;
  }

  private static boolean kybScreeningFailed(Evidence evidence) {
    return evidence.screening() == FAILED;
  }

  private static boolean onboardingIncomplete(Evidence evidence) {
    return evidence.screening() == Screening.CLEAR && evidence.onboarding() == INCOMPLETE;
  }

  private static boolean highRisk(Evidence evidence) {
    return evidence.risk() == HIGH;
  }

  private static boolean riskLevelNotYetUsable(Evidence evidence) {
    return riskLevelUnavailable(evidence) || riskDecidedBeforePepHit(evidence);
  }

  private static boolean riskLevelUnavailable(Evidence evidence) {
    return evidence.risk() == Risk.UNAVAILABLE;
  }

  private static boolean riskDecidedBeforePepHit(Evidence evidence) {
    return evidence.risk() == DECIDED_BEFORE_PEP_HIT;
  }

  private static boolean accountTakeoverSuspected(Evidence evidence, int signalsThatHold) {
    return evidence.takeoverSignals().size() >= signalsThatHold;
  }
}
