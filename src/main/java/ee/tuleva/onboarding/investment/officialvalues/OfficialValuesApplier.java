package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.WEIGHT_PERCENT_ABOVE_HARD_LIMIT;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Decision;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Written;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class OfficialValuesApplier {

  private final OfficialValuesCheckRepository checks;
  private final OfficialValuesApplicationRepository applications;
  private final OfficialValuesChecker checker;
  private final PositionLimitWriter positionLimits;
  private final FundLimitWriter fundLimits;
  private final ModelPortfolioWriter modelPortfolio;
  private final Clock clock;

  @Transactional
  public Decision apply(StoredCheck check) {
    var at = clock.instant();
    if (hasALaterApplicableCheck(check)) {
      return applications.save(OfficialValuesApplication.superseded(check.id(), at)).decision();
    }
    var outcome = checker.checkBeforeApplying(check.asRequest());
    if (!outcome.reasons().isEmpty()) {
      return applications
          .save(OfficialValuesApplication.refused(check.id(), outcome.reasons(), at))
          .decision();
    }
    var warnings =
        outcome.differences().stream()
            .filter(difference -> difference.field() == WEIGHT_PERCENT_ABOVE_HARD_LIMIT)
            .toList();
    return applications
        .save(OfficialValuesApplication.applied(check.id(), write(check), warnings, at))
        .decision();
  }

  private boolean hasALaterApplicableCheck(StoredCheck check) {
    String version =
        Objects.requireNonNull(
            check.version(), "Applicable check without a version: checkId=" + check.id());
    return checks.hasALaterApplicableCheck(check.document(), version, check.kind(), check.id());
  }

  private Written write(StoredCheck check) {
    return switch (check.kind()) {
      case POSITION_LIMIT -> positionLimits.write(check);
      case FUND_LIMIT -> fundLimits.write(check);
      case MODEL_PORTFOLIO -> modelPortfolio.write(check);
    };
  }
}
