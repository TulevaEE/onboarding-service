package ee.tuleva.onboarding.savings.fund.redemption;

import ee.tuleva.onboarding.aml.PersonRiskLevel;
import ee.tuleva.onboarding.aml.RiskLevelUnavailableException;
import ee.tuleva.onboarding.aml.RiskLevels;
import ee.tuleva.onboarding.aml.SanctionAndPepScreener;
import ee.tuleva.onboarding.aml.ScreeningStateComparison;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Screening;
import ee.tuleva.onboarding.user.User;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
class PersonRiskCheck {

  private final RiskLevels riskLevels;
  private final SanctionAndPepScreener sanctionAndPepScreener;
  private final ScreeningStateComparison screeningStateComparison;

  Risk riskOf(RedemptionRequest request, User user, Screening screening) {
    PersonRiskLevel level = riskLevels.riskLevel(request.getPartyId().code());
    if (level.isHigh()) {
      return Risk.HIGH;
    }
    if (screening == Screening.PEP_HIT && !pepHitIncludedIn(request, level, user)) {
      log.info(
          "Redemption party's TKF risk level was not decided after its PEP hit: id={},"
              + " tkfAssessedAt={}",
          request.getId(),
          level.tkfAssessedAt());
      return Risk.DECIDED_BEFORE_PEP_HIT;
    }
    if (!level.isAssessed()) {
      throw new RiskLevelUnavailableException(
          "aml-service has no TKF risk level for the person, so no nightly check has assessed them");
    }
    return Risk.NOT_HIGH;
  }

  private boolean pepHitIncludedIn(RedemptionRequest request, PersonRiskLevel level, User user) {
    Optional<Instant> pepHitAt = sanctionAndPepScreener.pepHitAt(user);
    screeningStateComparison.comparePepHitIncluded(request.getId(), user, level, pepHitAt);
    return pepHitAt.filter(level::accountsForPepHitAt).isPresent();
  }
}
