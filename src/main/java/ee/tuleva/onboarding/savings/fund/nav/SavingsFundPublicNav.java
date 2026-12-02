package ee.tuleva.onboarding.savings.fund.nav;

import static java.math.RoundingMode.HALF_UP;
import static org.springframework.transaction.annotation.Propagation.REQUIRES_NEW;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueWriter;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class SavingsFundPublicNav {

  private static final String NAV_PROVIDER = "TULEVA";
  private static final int INDEX_VALUES_DECIMAL_PLACES = 5;
  private static final int AUM_DECIMAL_PLACES = 2;
  private static final String THE_WEBSITE_ISSUING_AND_REDEMPTIONS_WAIT =
      "The website still shows the previous NAV, and issuing and redemptions wait until this one is released.";

  private final FundValueWriter fundValueWriter;
  private final FundValueQueries fundValueQueries;

  record PublicNavOfTheDate(@Nullable BigDecimal nav, @Nullable BigDecimal aum) {

    boolean isMissing() {
      return nav == null && aum == null;
    }

    boolean matches(BigDecimal navPerUnit, BigDecimal fundAum) {
      return nav != null && aum != null && sameNav(nav, navPerUnit) && sameAum(aum, fundAum);
    }

    private String describe() {
      return "publicNav=%s, publicAum=%s".formatted(plain(nav), plain(aum));
    }
  }

  @Transactional(propagation = REQUIRES_NEW)
  void publish(NavCalculationResult result) {
    if (result.fund().isSavingsFund()) {
      write(
          result.fund(),
          result.positionReportDate(),
          result.navPerUnit(),
          result.aum(),
          result.calculatedAt());
    }
  }

  @Transactional(propagation = REQUIRES_NEW)
  void write(
      TulevaFund fund, LocalDate navDate, BigDecimal navPerUnit, BigDecimal aum, Instant at) {
    fundValueWriter.save(new FundValue(fund.getIsin(), navDate, navPerUnit, NAV_PROVIDER, at));
    fundValueWriter.save(new FundValue(fund.getAumKey(), navDate, aum, NAV_PROVIDER, at));
    PublicNavOfTheDate stored = storedFor(fund, navDate);
    if (!stored.matches(navPerUnit, aum)) {
      throw new PublicNavNotStoredException(
          "Public NAV not stored as a pair, nothing written: fund=%s, navDate=%s, navPerUnit=%s, aum=%s, %s"
              .formatted(
                  fund.getCode(),
                  navDate,
                  navPerUnit.toPlainString(),
                  aum.toPlainString(),
                  stored.describe()));
    }
  }

  static class PublicNavNotStoredException extends RuntimeException {
    PublicNavNotStoredException(String message) {
      super(message);
    }
  }

  PublicNavOfTheDate storedFor(TulevaFund fund, LocalDate navDate) {
    if (!fund.isSavingsFund()) {
      return new PublicNavOfTheDate(null, null);
    }
    return new PublicNavOfTheDate(
        storedValue(fund.getIsin(), navDate), storedValue(fund.getAumKey(), navDate));
  }

  Optional<String> differenceFrom(NavCalculationResult result) {
    if (!result.fund().isSavingsFund()) {
      return Optional.empty();
    }
    PublicNavOfTheDate stored = storedFor(result.fund(), result.positionReportDate());
    if (differs(stored.nav(), result.navPerUnit(), INDEX_VALUES_DECIMAL_PLACES)
        || differs(stored.aum(), result.aum(), AUM_DECIMAL_PLACES)) {
      return Optional.of(
          "The public NAV in index_values differs from the recalculation: publicNav=%s, recalculatedNav=%s, publicAum=%s, recalculatedAum=%s"
              .formatted(
                  plain(stored.nav()),
                  result.navPerUnit().toPlainString(),
                  plain(stored.aum()),
                  result.aum().toPlainString()));
    }
    return Optional.empty();
  }

  Optional<String> whatAHoldMeansForThePublicNav(NavCalculationResult result) {
    return whatItMeansForThePublicNav(
        result.fund(),
        result.positionReportDate(),
        result.navPerUnit(),
        result.aum(),
        "The website, issuing and redemptions already use this NAV (it is in index_values), but SEB does not have it yet: release it again to send it to SEB.");
  }

  Optional<String> whatAnUnsentNavMeansForThePublicNav(
      TulevaFund fund, LocalDate navDate, BigDecimal navPerUnit, BigDecimal aum) {
    return whatItMeansForThePublicNav(
        fund,
        navDate,
        navPerUnit,
        aum,
        "The website, issuing and redemptions already use the NAV in index_values for this date, but SEB does not have it yet.");
  }

  private Optional<String> whatItMeansForThePublicNav(
      TulevaFund fund,
      LocalDate navDate,
      BigDecimal navPerUnit,
      BigDecimal aum,
      String alreadyPublic) {
    if (!fund.isSavingsFund()) {
      return Optional.empty();
    }
    PublicNavOfTheDate stored = storedFor(fund, navDate);
    if (stored.isMissing()) {
      return Optional.of(THE_WEBSITE_ISSUING_AND_REDEMPTIONS_WAIT);
    }
    if (stored.matches(navPerUnit, aum)) {
      return Optional.of(alreadyPublic);
    }
    return Optional.of(
        "index_values holds another NAV for this date (%s): correct it by hand first, the release refuses while it differs."
            .formatted(stored.describe()));
  }

  private @Nullable BigDecimal storedValue(String key, LocalDate navDate) {
    return fundValueQueries.getValueForDate(key, navDate).map(FundValue::value).orElse(null);
  }

  private static boolean differs(@Nullable BigDecimal stored, BigDecimal recalculated, int scale) {
    return stored != null
        && stored.setScale(scale, HALF_UP).compareTo(recalculated.setScale(scale, HALF_UP)) != 0;
  }

  private static boolean sameNav(BigDecimal stored, BigDecimal navPerUnit) {
    return !differs(stored, navPerUnit, INDEX_VALUES_DECIMAL_PLACES);
  }

  private static boolean sameAum(BigDecimal stored, BigDecimal aum) {
    return !differs(stored, aum, AUM_DECIMAL_PLACES);
  }

  private static String plain(@Nullable BigDecimal value) {
    return value == null ? "not stored" : value.toPlainString();
  }
}
