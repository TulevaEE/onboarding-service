package ee.tuleva.onboarding.aml.alert;

import static ee.tuleva.onboarding.testsupport.ApplicationYaml.blank;
import static ee.tuleva.onboarding.testsupport.ApplicationYaml.without;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.testsupport.ApplicationYaml;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class TkfVolumeAlertPropertiesTest {

  private static final List<String> LIMITS =
      List.of(
          "AML_TKF_VOLUME_NEW_CLIENT_MONTHLY=4000", "AML_TKF_VOLUME_EXISTING_CLIENT_MONTHLY=9000");

  @Test
  void productionReadsEachLimitFromItsEnvironmentVariable() {
    productionWith(LIMITS)
        .run(
            context ->
                assertThat(context.getBean(TkfVolumeAlertProperties.class))
                    .isEqualTo(
                        new TkfVolumeAlertProperties(
                            new BigDecimal("4000"), new BigDecimal("9000"))));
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
    ApplicationYaml.startedAs(profile, TkfVolumeAlertConfiguration.class)
        .run(context -> assertThat(context).hasNotFailed());
  }

  @ParameterizedTest
  @ValueSource(strings = {"new-client-monthly=0", "existing-client-monthly=-1"})
  void aLimitThatIsNotPositiveFailsAtStartupRatherThanAlertingOnEveryFlow(String limit) {
    productionWith(LIMITS)
        .withPropertyValues("tkf-volume-alert." + limit)
        .run(context -> assertThat(context).hasFailed());
  }

  private static ApplicationContextRunner productionWith(List<String> limits) {
    return ApplicationYaml.startedAs("production", TkfVolumeAlertConfiguration.class)
        .withPropertyValues(limits.toArray(String[]::new));
  }
}
