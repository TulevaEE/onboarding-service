package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldPropertiesFixture.redemptionHoldProperties;
import static ee.tuleva.onboarding.testsupport.ApplicationYaml.blank;
import static ee.tuleva.onboarding.testsupport.ApplicationYaml.without;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.testsupport.ApplicationYaml;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RedemptionHoldPropertiesTest {

  private static final List<String> LIMITS =
      List.of(
          "AML_LARGE_PAYOUT_ABOVE_EUR=2500",
          "AML_LARGE_PAYOUT_PERCENTAGE_ABOVE=60",
          "AML_NEW_IBAN_WITHIN=45d",
          "AML_CONTACT_CHANGED_WITHIN=36h",
          "AML_TAKEOVER_SIGNALS_THAT_HOLD=3",
          "AML_RESIDENCE_CHANGED_WITHIN=50d");

  @Test
  void testContextsGetTheLimitsOfTheFixture() {
    new ApplicationContextRunner()
        .withUserConfiguration(RedemptionHoldConfiguration.class)
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .run(
            context ->
                assertThat(context.getBean(RedemptionHoldProperties.class))
                    .isEqualTo(redemptionHoldProperties()));
  }

  @Test
  void productionReadsEachLimitFromItsEnvironmentVariable() {
    productionWith(LIMITS)
        .run(
            context ->
                assertThat(context.getBean(RedemptionHoldProperties.class))
                    .isEqualTo(redemptionHoldProperties()));
  }

  @ParameterizedTest
  @FieldSource("LIMITS")
  void productionDoesNotStartWithoutALimit(String limit) {
    productionWith(without(limit, LIMITS)).run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest
  @FieldSource("LIMITS")
  void productionDoesNotStartWithABlankLimit(String limit) {
    productionWith(blank(limit, LIMITS)).run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest
  @ValueSource(strings = {"dev", "staging"})
  void devAndStagingStartWithoutTheEnvironmentVariables(String profile) {
    ApplicationYaml.startedAs(profile, RedemptionHoldConfiguration.class)
        .run(context -> assertThat(context).hasNotFailed());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "large-payout-above-eur=0",
        "large-payout-above-eur=-1",
        "large-payout-percentage-above=0",
        "large-payout-percentage-above=100",
        "new-iban-within=0d",
        "contact-changed-within=0h",
        "signals-that-hold=0",
        "signals-that-hold=4",
        "residence-changed-within=0d"
      })
  void aLimitThatWouldHoldEveryPayoutOrNoneFailsAtStartup(String limit) {
    productionWith(LIMITS)
        .withPropertyValues("redemption-hold." + limit)
        .run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"new-iban-within=45", "contact-changed-within=36", "residence-changed-within=50"})
  void aWindowWithoutItsUnitFailsAtStartupRatherThanLastingMilliseconds(String window) {
    productionWith(LIMITS)
        .withPropertyValues("redemption-hold." + window)
        .run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "large-payout-above-eur=0.01",
        "large-payout-percentage-above=1",
        "large-payout-percentage-above=99",
        "signals-that-hold=1",
        "new-iban-within=1h",
        "contact-changed-within=1h",
        "residence-changed-within=1h"
      })
  void aLimitAtTheEdgeOfItsRangeStartsTheContext(String limit) {
    productionWith(LIMITS)
        .withPropertyValues("redemption-hold." + limit)
        .run(context -> assertThat(context).hasNotFailed());
  }

  private static ApplicationContextRunner productionWith(List<String> limits) {
    return ApplicationYaml.startedAs("production", RedemptionHoldConfiguration.class)
        .withPropertyValues(limits.toArray(String[]::new));
  }
}
