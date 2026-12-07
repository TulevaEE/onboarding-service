package ee.tuleva.onboarding.savings;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FundNavProviderTest {

  private static final String ISIN = "EE0000003283";
  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");

  @Mock private FundValueQueries fundValueQueries;
  @Mock private FundNavQueryService fundNavQueryService;
  private final PublicHolidays publicHolidays = new PublicHolidays();

  private FundNavProvider provider(String timeInTallinn) {
    var instant = java.time.LocalDateTime.parse(timeInTallinn).atZone(TALLINN).toInstant();
    var clock = Clock.fixed(instant, TALLINN);
    return new FundNavProvider(fundValueQueries, fundNavQueryService, publicHolidays, clock);
  }

  @Test
  void findDealingDayWaitingForTheRelease_isTheHeldDayOfAnOrderFromAnEarlierDealingDay() {
    var monday = LocalDate.of(2025, 1, 13);
    var tuesday = LocalDate.of(2025, 1, 14);
    var mondayOrder =
        java.time.LocalDateTime.parse("2025-01-13T15:00:00").atZone(TALLINN).toInstant();
    var tuesdayOrder =
        java.time.LocalDateTime.parse("2025-01-14T15:00:00").atZone(TALLINN).toInstant();
    given(fundValueQueries.getValueForDate(ISIN, monday)).willReturn(Optional.empty());
    given(fundNavQueryService.isHeldForReview("TKF100", monday)).willReturn(true);

    assertThat(
            provider("2025-01-15T16:01:00")
                .findDealingDayWaitingForTheRelease(
                    TKF100, tuesday, List.of(tuesdayOrder, mondayOrder)))
        .hasValue(monday);
  }

  @Test
  void
      findDealingDayWaitingForTheRelease_isEmptyOnceEveryDealingDaysNavIsPublic_evenBeforeSebHasThem() {
    var monday = LocalDate.of(2025, 1, 13);
    var tuesday = LocalDate.of(2025, 1, 14);
    lenient().when(fundNavQueryService.isHeldForReview(eq("TKF100"), any())).thenReturn(true);
    var mondayOrder =
        java.time.LocalDateTime.parse("2025-01-13T15:00:00").atZone(TALLINN).toInstant();
    given(fundValueQueries.getValueForDate(eq(ISIN), any()))
        .willReturn(
            Optional.of(new FundValue(ISIN, monday, new BigDecimal("1.4100"), "TULEVA", null)));

    assertThat(
            provider("2025-01-15T16:01:00")
                .findDealingDayWaitingForTheRelease(TKF100, tuesday, List.of(mondayOrder)))
        .isEmpty();
  }

  @Test
  void findDealingDayWaitingForTheRelease_isTheBatchsOwnDealingDayWhenThatOneIsHeld() {
    var tuesday = LocalDate.of(2025, 1, 14);
    given(fundValueQueries.getValueForDate(ISIN, tuesday)).willReturn(Optional.empty());
    given(fundNavQueryService.isHeldForReview("TKF100", tuesday)).willReturn(true);

    assertThat(
            provider("2025-01-15T16:01:00")
                .findDealingDayWaitingForTheRelease(TKF100, tuesday, List.of()))
        .hasValue(tuesday);
  }

  @Test
  void isWaitingForTheRelease_whileTheDealingDaysNavIsHeldAndNotPublic() {
    var dealingDay = LocalDate.of(2025, 1, 14);
    given(fundValueQueries.getValueForDate(ISIN, dealingDay)).willReturn(Optional.empty());
    given(fundNavQueryService.isHeldForReview("TKF100", dealingDay)).willReturn(true);

    assertThat(provider("2025-01-15T16:01:00").isWaitingForTheRelease(TKF100, dealingDay)).isTrue();
  }

  @Test
  void isWaitingForTheRelease_notOnceTheReleaseWroteThePublicNav_evenBeforeSebHasIt() {
    var dealingDay = LocalDate.of(2025, 1, 14);
    lenient().when(fundNavQueryService.isHeldForReview("TKF100", dealingDay)).thenReturn(true);
    given(fundValueQueries.getValueForDate(ISIN, dealingDay))
        .willReturn(
            Optional.of(new FundValue(ISIN, dealingDay, new BigDecimal("1.4066"), "TULEVA", null)));

    assertThat(provider("2025-01-15T16:01:00").isWaitingForTheRelease(TKF100, dealingDay))
        .isFalse();
  }

  @Test
  void isWaitingForTheRelease_notForANavThatIsMissingWithoutAHold() {
    var dealingDay = LocalDate.of(2025, 1, 14);
    given(fundValueQueries.getValueForDate(ISIN, dealingDay)).willReturn(Optional.empty());
    given(fundNavQueryService.isHeldForReview("TKF100", dealingDay)).willReturn(false);

    assertThat(provider("2025-01-15T16:01:00").isWaitingForTheRelease(TKF100, dealingDay))
        .isFalse();
  }

  @Test
  void safeMaxNavDate_afterCutoffOnWorkingDay_returnsPreviousWorkingDay() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);

    assertThat(provider.safeMaxNavDate()).isEqualTo(yesterday);
  }

  @Test
  void safeMaxNavDate_atExactlyCutoffOnWorkingDay_returnsPreviousWorkingDay() {
    var provider = provider("2025-01-15T16:00:00");
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);

    assertThat(provider.safeMaxNavDate()).isEqualTo(yesterday);
  }

  @Test
  void safeMaxNavDate_beforeCutoffOnWorkingDay_returnsTwoWorkingDaysBack() {
    var provider = provider("2025-01-15T10:00:00");
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    LocalDate twoDaysBack = LocalDate.of(2025, 1, 13);

    assertThat(provider.safeMaxNavDate()).isEqualTo(twoDaysBack);
  }

  @Test
  void safeMaxNavDate_onMondayAfterChristmas_skipsHolidayStretchAndWeekend() {
    var provider = provider("2025-12-29T10:00:00");
    LocalDate mondayDec29 = LocalDate.of(2025, 12, 29);
    LocalDate previousWorkingTuesdayDec23 = LocalDate.of(2025, 12, 23);
    LocalDate twoWorkingDaysBackMondayDec22 = LocalDate.of(2025, 12, 22);

    assertThat(provider.safeMaxNavDate()).isEqualTo(twoWorkingDaysBackMondayDec22);
  }

  @Test
  void safeMaxNavDate_onSaturday_returnsTwoWorkingDaysBack() {
    var provider = provider("2025-01-18T12:00:00");
    LocalDate saturday = LocalDate.of(2025, 1, 18);
    LocalDate friday = LocalDate.of(2025, 1, 17);
    LocalDate thursday = LocalDate.of(2025, 1, 16);

    assertThat(provider.safeMaxNavDate()).isEqualTo(thursday);
  }

  @Test
  void getCurrentNav_usesDateBoundedQuery() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    var fundValue =
        new FundValue(ISIN, yesterday, new BigDecimal("9.69940"), "TULEVA", Instant.now());
    when(fundValueQueries.getLatestValue(ISIN, yesterday)).thenReturn(Optional.of(fundValue));

    assertThat(provider.getDisplayNav(TKF100)).isEqualByComparingTo("9.6994");
  }

  @Test
  void getCurrentNav_throwsWhenNoNavFound() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate yesterday = LocalDate.of(2025, 1, 14);
    when(fundValueQueries.getLatestValue(ISIN, yesterday)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> provider.getDisplayNav(TKF100))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void getVerifiedNav_returnsNavDatedOnTheDealingDate() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate dealingDate = LocalDate.of(2025, 1, 14);
    LocalDate previousDealingDate = LocalDate.of(2025, 1, 13);
    var fundValue =
        new FundValue(ISIN, dealingDate, new BigDecimal("9.6994"), "TULEVA", Instant.now());
    var previousValue =
        new FundValue(ISIN, previousDealingDate, new BigDecimal("9.6500"), "TULEVA", Instant.now());
    when(fundValueQueries.getLatestValue(ISIN, dealingDate)).thenReturn(Optional.of(fundValue));
    when(fundValueQueries.getLatestValue(ISIN, previousDealingDate))
        .thenReturn(Optional.of(previousValue));

    assertThat(provider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate))
        .isEqualByComparingTo("9.6994");
  }

  @Test
  void getVerifiedNav_throwsWhenNewestNavPredatesTheDealingDate() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate dealingDate = LocalDate.of(2025, 1, 14);
    var staleValue =
        new FundValue(
            ISIN, LocalDate.of(2025, 1, 10), new BigDecimal("9.6994"), "TULEVA", Instant.now());
    when(fundValueQueries.getLatestValue(ISIN, dealingDate)).thenReturn(Optional.of(staleValue));

    assertThatThrownBy(() -> provider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void getVerifiedNav_throwsWhenNoNavExistsOnOrBeforeTheDealingDate() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate dealingDate = LocalDate.of(2025, 1, 14);
    when(fundValueQueries.getLatestValue(ISIN, dealingDate)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> provider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void getVerifiedNav_comparesAgainstThePreviousWorkingDayAcrossAWeekend() {
    var provider = provider("2025-01-15T15:30:00");
    LocalDate dealingDate = LocalDate.of(2025, 1, 13);
    LocalDate previousDealingDate = LocalDate.of(2025, 1, 10);
    var fundValue =
        new FundValue(ISIN, dealingDate, new BigDecimal("9.6500"), "TULEVA", Instant.now());
    var previousValue =
        new FundValue(ISIN, previousDealingDate, new BigDecimal("9.6000"), "TULEVA", Instant.now());
    when(fundValueQueries.getLatestValue(ISIN, dealingDate)).thenReturn(Optional.of(fundValue));
    when(fundValueQueries.getLatestValue(ISIN, previousDealingDate))
        .thenReturn(Optional.of(previousValue));

    assertThat(provider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate))
        .isEqualByComparingTo("9.6500");
  }

  @Test
  void getVerifiedNav_throwsWhenNavDeviatesMoreThan20Percent() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate dealingDate = LocalDate.of(2025, 1, 14);
    LocalDate previousDealingDate = LocalDate.of(2025, 1, 13);
    var currentNav =
        new FundValue(ISIN, dealingDate, new BigDecimal("500.0000"), "TULEVA", Instant.now());
    var previousNav =
        new FundValue(
            ISIN, previousDealingDate, new BigDecimal("10.0000"), "TULEVA", Instant.now());
    when(fundValueQueries.getLatestValue(ISIN, dealingDate)).thenReturn(Optional.of(currentNav));
    when(fundValueQueries.getLatestValue(ISIN, previousDealingDate))
        .thenReturn(Optional.of(previousNav));

    assertThatThrownBy(() -> provider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void getVerifiedNav_allowsNavChangeWithin20Percent() {
    var provider = provider("2025-01-15T17:00:00");
    LocalDate dealingDate = LocalDate.of(2025, 1, 14);
    LocalDate previousDealingDate = LocalDate.of(2025, 1, 13);
    var currentNav =
        new FundValue(ISIN, dealingDate, new BigDecimal("10.5000"), "TULEVA", Instant.now());
    var previousNav =
        new FundValue(
            ISIN, previousDealingDate, new BigDecimal("10.0000"), "TULEVA", Instant.now());
    when(fundValueQueries.getLatestValue(ISIN, dealingDate)).thenReturn(Optional.of(currentNav));
    when(fundValueQueries.getLatestValue(ISIN, previousDealingDate))
        .thenReturn(Optional.of(previousNav));

    assertThat(provider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate))
        .isEqualByComparingTo("10.5000");
  }
}
