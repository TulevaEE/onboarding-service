package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.AmlCheckType.SANCTION;
import static ee.tuleva.onboarding.aml.PersonRiskLevel.Level.NOT_HIGH;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import ee.tuleva.onboarding.aml.MandateAmlGate.RecentChecks;
import ee.tuleva.onboarding.aml.PersonRiskLevel;
import ee.tuleva.onboarding.aml.ScreeningStateComparison;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import ee.tuleva.onboarding.time.ClockConfig;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ScreeningStateComparisonWiringTest {

  private static final PersonImpl PERSON = new PersonImpl("38888888888", "Peeter", "Meeter");
  private static final RecentChecks SANCTION_CLEAR =
      new RecentChecks(Set.of(SANCTION), Set.of(SANCTION));
  private static final UUID REDEMPTION_ID = UUID.fromString("5b1279b7-45dd-42b9-8d61-769c54bbb1ce");
  private static final Instant DECIDED_AT = Instant.parse("2026-08-27T01:15:00Z");
  private static final String STATE =
      "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": false, \"pepHitSince\": null}";

  private final List<String> requestedPaths = new CopyOnWriteArrayList<>();
  private HttpServer amlService;

  @BeforeEach
  void startAmlService() throws IOException {
    amlService = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    amlService.createContext(
        "/",
        exchange -> {
          requestedPaths.add(exchange.getRequestURI().getPath());
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, STATE.getBytes(UTF_8).length);
          exchange.getResponseBody().write(STATE.getBytes(UTF_8));
          exchange.close();
        });
    amlService.start();
  }

  @AfterEach
  void stopAmlService() {
    amlService.stop(0);
  }

  @Test
  void comparesWithAmlServicesScreeningState() {
    contextRunner()
        .run(
            context -> {
              assertThat(context)
                  .getBean(ScreeningStateComparison.class)
                  .isInstanceOf(AmlServiceScreeningStateComparison.class);
              context
                  .getBean(ScreeningStateComparison.class)
                  .compareMandateGate(PERSON, SANCTION_CLEAR);
              assertThat(requestedPaths).containsExactly("/v1/screening-states/persons");
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"dev", "staging"})
  void comparesNothingInDevAndStagingWithoutAskingAmlService(String profile) {
    contextRunner()
        .withPropertyValues("spring.profiles.active=" + profile)
        .run(
            context -> {
              assertThat(context)
                  .getBean(ScreeningStateComparison.class)
                  .isInstanceOf(DevScreeningStateComparison.class);
              assertThat(context).doesNotHaveBean(AmlServiceScreeningStateComparison.class);
              var comparison = context.getBean(ScreeningStateComparison.class);
              comparison.compareMandateGate(PERSON, SANCTION_CLEAR);
              comparison.comparePepHitIncluded(
                  REDEMPTION_ID,
                  PERSON,
                  new PersonRiskLevel(NOT_HIGH, DECIDED_AT),
                  Optional.of(DECIDED_AT));
              assertThat(requestedPaths).isEmpty();
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"production", "test", "ci,test", "pg,test"})
  void comparesWithAmlServiceInEveryOtherProfile(String profiles) {
    contextRunner()
        .withPropertyValues("spring.profiles.active=" + profiles)
        .run(
            context ->
                assertThat(context)
                    .getBean(ScreeningStateComparison.class)
                    .isInstanceOf(AmlServiceScreeningStateComparison.class));
  }

  private ApplicationContextRunner contextRunner() {
    return new ApplicationContextRunner()
        .withUserConfiguration(
            ClockConfig.class,
            AmlServiceConfiguration.class,
            AmlServiceScreeningStateComparisonConfiguration.class,
            DevScreeningStateComparison.class)
        .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
        .withPropertyValues(
            "aml-service.url=http://127.0.0.1:" + amlService.getAddress().getPort(),
            "aml-service.api-token=test-api-token-of-at-least-thirty-two-characters",
            "aml-service.connect-timeout=5s",
            "aml-service.read-timeout=60s",
            "aml-service.high-risk-connect-timeout=1s",
            "aml-service.high-risk-read-timeout=2s",
            "aml-service.kyc-onboarding-connect-timeout=1s",
            "aml-service.kyc-onboarding-read-timeout=3s",
            "aml-service.screening-connect-timeout=5s",
            "aml-service.screening-read-timeout=118s",
            "aml-service.screening-state-connect-timeout=1s",
            "aml-service.screening-state-read-timeout=2s");
  }
}
