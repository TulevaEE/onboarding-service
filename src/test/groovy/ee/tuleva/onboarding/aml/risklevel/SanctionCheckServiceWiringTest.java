package ee.tuleva.onboarding.aml.risklevel;

import static ch.qos.logback.classic.Level.INFO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.context.annotation.FilterType.ASSIGNABLE_TYPE;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

class SanctionCheckServiceWiringTest {

  private static final String THROUGH_AML_SERVICE = "amlServiceSanctionCheckService";
  private static final String AGAINST_YENTE = "openSanctionsService";
  private static final String DEV_MOCK = "devSanctionCheckService";

  private final Logger amlServiceLogger =
      (Logger) LoggerFactory.getLogger(AmlServiceSanctionCheckServiceConfiguration.class);
  private final Logger yenteLogger =
      (Logger) LoggerFactory.getLogger("ee.tuleva.onboarding.aml.sanctions.OpenSanctionsService");
  private final ListAppender<ILoggingEvent> amlServiceLog = new ListAppender<>();
  private final ListAppender<ILoggingEvent> yenteLog = new ListAppender<>();

  @BeforeEach
  void attachLogAppenders() {
    amlServiceLog.start();
    amlServiceLogger.addAppender(amlServiceLog);
    yenteLog.start();
    yenteLogger.addAppender(yenteLog);
  }

  @AfterEach
  void detachLogAppenders() {
    amlServiceLogger.detachAppender(amlServiceLog);
    yenteLogger.detachAppender(yenteLog);
  }

  @Test
  void logsOnceAtStartupThatScreeningGoesThroughAmlService() {
    assertScreensWith(THROUGH_AML_SERVICE, "production", "aml-service.screening.enabled=true");

    assertThat(amlServiceLog.list).extracting(ILoggingEvent::getLevel).containsExactly(INFO);
    assertThat(yenteLog.list).isEmpty();
  }

  @Test
  void logsOnceAtStartupThatScreeningGoesToYenteDirectly() {
    assertScreensWith(AGAINST_YENTE, "production", "aml-service.screening.enabled=false");

    assertThat(yenteLog.list).extracting(ILoggingEvent::getLevel).containsExactly(INFO);
    assertThat(amlServiceLog.list).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"production", "test", "ci,test", "pg,test"})
  void screensThroughAmlServiceWhenSwitchedOn(String profiles) {
    assertScreensWith(THROUGH_AML_SERVICE, profiles, "aml-service.screening.enabled=true");
  }

  @ParameterizedTest
  @ValueSource(strings = {"production", "test", "ci,test", "pg,test"})
  void screensAgainstYenteWhenSwitchedOff(String profiles) {
    assertScreensWith(AGAINST_YENTE, profiles, "aml-service.screening.enabled=false");
  }

  @ParameterizedTest
  @ValueSource(strings = {"TRUE", "True"})
  void screensThroughAmlServiceWhenSwitchedOnInAnyCase(String enabled) {
    assertScreensWith(
        THROUGH_AML_SERVICE, "production", "aml-service.screening.enabled=" + enabled);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "yes", "1", "on", "flase"})
  void screensAgainstYenteWhenTheSwitchHoldsAnythingButTrue(String enabled) {
    assertScreensWith(AGAINST_YENTE, "production", "aml-service.screening.enabled=" + enabled);
  }

  @ParameterizedTest
  @ValueSource(strings = {"production", "test", "ci,test", "pg,test"})
  void screensAgainstYenteWhenTheSwitchIsNotSet(String profiles) {
    assertScreensWith(AGAINST_YENTE, profiles);
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "false"})
  void screensAgainstYenteInStagingWhichHasNoAmlServiceEvenWhenSwitchedOn(String enabled) {
    assertScreensWith(AGAINST_YENTE, "staging", "aml-service.screening.enabled=" + enabled);
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "false"})
  void answersWithTheMockInDevEvenWhenSwitchedOn(String enabled) {
    assertScreensWith(DEV_MOCK, "dev", "aml-service.screening.enabled=" + enabled);
  }

  private void assertScreensWith(String beanName, String profiles, String... properties) {
    contextRunner()
        .withPropertyValues("spring.profiles.active=" + profiles)
        .withPropertyValues(properties)
        .run(
            context ->
                assertThat(context.getBeanNamesForType(PepAndSanctionCheckService.class))
                    .containsExactly(beanName));
  }

  private ApplicationContextRunner contextRunner() {
    return new ApplicationContextRunner()
        .withInitializer(
            context ->
                context
                    .getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
        .withUserConfiguration(
            AmlServiceConfiguration.class,
            AmlServiceSanctionCheckServiceConfiguration.class,
            SanctionCheckServices.class)
        .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
        .withBean(RestTemplateBuilder.class, () -> new RestTemplateBuilder())
        .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
        .withBean(
            AmlServiceVerdictComparison.class,
            () -> new AmlServiceVerdictComparison(new SimpleMeterRegistry()))
        .withPropertyValues(
            "opensanctions.url=https://yente.test",
            "aml-service.url=https://aml-service.test",
            "aml-service.connect-timeout=5s",
            "aml-service.read-timeout=60s",
            "aml-service.high-risk-connect-timeout=1s",
            "aml-service.high-risk-read-timeout=2s",
            "aml-service.kyc-onboarding-connect-timeout=1s",
            "aml-service.kyc-onboarding-read-timeout=3s",
            "aml-service.screening-connect-timeout=5s",
            "aml-service.screening-read-timeout=118s");
  }

  @Configuration
  @ComponentScan(
      basePackageClasses = PepAndSanctionCheckService.class,
      useDefaultFilters = false,
      includeFilters = @Filter(type = ASSIGNABLE_TYPE, classes = PepAndSanctionCheckService.class))
  static class SanctionCheckServices {}
}
