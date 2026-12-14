package ee.tuleva.onboarding.withdrawals.takeover;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PayoutTakeoverPropertiesTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(PayoutTakeoverConfiguration.class);

  @Test
  void theApplicationConfigurationStartsFromTheTkfPayoutHoldThresholds() {
    contextRunner
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .run(
            context ->
                assertThat(context.getBean(PayoutTakeoverProperties.class))
                    .isEqualTo(
                        new PayoutTakeoverProperties(
                            Duration.ofHours(72),
                            Duration.ofDays(30),
                            80,
                            2,
                            Duration.ofSeconds(5),
                            2,
                            100)));
  }

  @Test
  void theThresholdsAreReadFromTheirProperties() {
    contextRunner
        .withPropertyValues(
            "payout-takeover.contact-changed-within=24h",
            "payout-takeover.new-iban-within=14d",
            "payout-takeover.large-payout-percentage-above=50",
            "payout-takeover.signals-that-hold=3",
            "payout-takeover.check-timeout=2s",
            "payout-takeover.threads=4",
            "payout-takeover.queue-capacity=20")
        .run(
            context ->
                assertThat(context.getBean(PayoutTakeoverProperties.class))
                    .isEqualTo(
                        new PayoutTakeoverProperties(
                            Duration.ofHours(24),
                            Duration.ofDays(14),
                            50,
                            3,
                            Duration.ofSeconds(2),
                            4,
                            20)));
  }

  @Test
  void aMissingThresholdFailsAtStartupRatherThanAtTheFirstSignedPayout() {
    contextRunner
        .withPropertyValues(validPropertiesWithout("signals-that-hold"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void theValidPropertiesStartTheContext() {
    contextRunner
        .withPropertyValues(validPropertiesWith("signals-that-hold=4"))
        .run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void moreSignalsToHoldThanThereAreSignalsFailsAtStartupRatherThanNeverHolding() {
    contextRunner
        .withPropertyValues(validPropertiesWith("signals-that-hold=5"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void aTimeoutThatIsNotPositiveFailsAtStartupRatherThanLeavingEveryVerdictIncomplete() {
    contextRunner
        .withPropertyValues(validPropertiesWith("check-timeout=0s"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void aTimeoutOfAFractionOfASecondFailsAtStartupAsTransactionTimeoutsAreWholeSeconds() {
    contextRunner
        .withPropertyValues(validPropertiesWith("check-timeout=1500ms"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void aPercentageThatIsNotPositiveFailsAtStartupRatherThanCallingEveryPayoutLarge() {
    contextRunner
        .withPropertyValues(validPropertiesWith("large-payout-percentage-above=0"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void aPercentageOfAHundredOrMoreFailsAtStartupRatherThanNeverCallingAPayoutLarge() {
    contextRunner
        .withPropertyValues(validPropertiesWith("large-payout-percentage-above=100"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void aPercentageOfNinetyNineStartsTheContext() {
    contextRunner
        .withPropertyValues(validPropertiesWith("large-payout-percentage-above=99"))
        .run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void noThreadsFailsAtStartupRatherThanNeverMeasuring() {
    contextRunner
        .withPropertyValues(validPropertiesWith("threads=0"))
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void noQueueFailsAtStartupRatherThanDroppingEveryOtherMeasurement() {
    contextRunner
        .withPropertyValues(validPropertiesWith("queue-capacity=0"))
        .run(context -> assertThat(context).hasFailed());
  }

  private static String[] validPropertiesWith(String override) {
    String name = override.substring(0, override.indexOf('='));
    return Stream.concat(
            Stream.of(validPropertiesWithout(name)), Stream.of("payout-takeover." + override))
        .toArray(String[]::new);
  }

  private static String[] validPropertiesWithout(String name) {
    return Stream.of(
            "contact-changed-within=24h",
            "new-iban-within=14d",
            "large-payout-percentage-above=50",
            "signals-that-hold=2",
            "check-timeout=2s",
            "threads=1",
            "queue-capacity=10")
        .filter(property -> !property.startsWith(name + "="))
        .map(property -> "payout-takeover." + property)
        .toArray(String[]::new);
  }
}
