package ee.tuleva.onboarding.aml.risklevel;

import static ch.qos.logback.classic.Level.INFO;
import static ch.qos.logback.classic.Level.WARN;
import static ee.tuleva.onboarding.aml.AmlCheckType.POLITICALLY_EXPOSED_PERSON_AUTO;
import static ee.tuleva.onboarding.aml.AmlCheckType.SANCTION;
import static ee.tuleva.onboarding.aml.PersonRiskLevel.Level.NOT_ASSESSED;
import static ee.tuleva.onboarding.aml.PersonRiskLevel.Level.NOT_HIGH;
import static java.time.Duration.ofSeconds;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Named.named;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpStatus.FOUND;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;
import static org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.aml.MandateAmlGate.RecentChecks;
import ee.tuleva.onboarding.aml.PersonRiskLevel;
import ee.tuleva.onboarding.time.MutableClock;
import ee.tuleva.onboarding.user.User;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;

class AmlServiceScreeningStateComparisonTest {

  private static final String BASE_URL = "https://aml-service.test";
  private static final String STATES_URL = BASE_URL + "/v1/screening-states/persons";
  private static final String API_TOKEN = "test-api-token-of-at-least-thirty-two-characters";
  private static final String PERSONAL_CODE = "38888888888";
  private static final UUID REDEMPTION_ID = UUID.fromString("5b1279b7-45dd-42b9-8d61-769c54bbb1ce");

  private static final Instant TUESDAY_NOON = Instant.parse("2026-08-25T09:00:00Z");
  private static final Instant WEDNESDAY_NOON = Instant.parse("2026-08-26T09:00:00Z");
  private static final Instant THURSDAY_NIGHT = Instant.parse("2026-08-27T01:15:00Z");
  private static final Instant FRIDAY_NOON = Instant.parse("2026-08-28T09:00:00Z");
  private static final PersonRiskLevel NOT_HIGH_DECIDED_THURSDAY_NIGHT =
      new PersonRiskLevel(NOT_HIGH, THURSDAY_NIGHT);

  private static final RecentChecks SANCTION_CLEAR_PEP_HIT =
      new RecentChecks(Set.of(SANCTION, POLITICALLY_EXPOSED_PERSON_AUTO), Set.of(SANCTION));

  private static final String SANCTION_PASSES_PEP_FAILS =
      """
      {"mandateSanctionPasses": true, "mandatePepPasses": false, "pepHitSince": null}
      """;

  private final User user =
      User.builder()
          .id(7L)
          .personalCode(PERSONAL_CODE)
          .firstName("Peeter")
          .lastName("Meeter")
          .build();

  private final MutableClock clock = new MutableClock(FRIDAY_NOON);
  private final RestClient.Builder restClientBuilder = RestClient.builder().baseUrl(BASE_URL);
  private final MockRestServiceServer server =
      MockRestServiceServer.bindTo(restClientBuilder).build();
  private final RestClient screeningStateRestClient = restClientBuilder.build();
  private final AmlServiceScreeningStateComparison comparison = comparison(API_TOKEN);

  private final Logger logger =
      (Logger) LoggerFactory.getLogger(AmlServiceScreeningStateComparison.class);
  private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

  @BeforeEach
  void attachLogAppender() {
    logAppender.start();
    logger.addAppender(logAppender);
  }

  @AfterEach
  void detachLogAppender() {
    logger.detachAppender(logAppender);
  }

  @AfterEach
  void clearSynchronization() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void asksForThePersonsScreeningStateByPersonalCodeWithTheBearerToken() {
    server
        .expect(once(), requestTo(STATES_URL))
        .andExpect(method(POST))
        .andExpect(header(AUTHORIZATION, "Bearer " + API_TOKEN))
        .andExpect(content().json("{\"personalCode\": \"38888888888\"}", true))
        .andRespond(withSuccess(SANCTION_PASSES_PEP_FAILS, APPLICATION_JSON));

    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    server.verify();
  }

  @Test
  void logsOneInfoWhereBothMandateLegsAgree() {
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);

    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(tuple(INFO, new Object[] {"mandate"}));
  }

  @Test
  void warnsOnceWithBothLegsWhereTheMandateSanctionLegDiffers() {
    givenAmlServiceAnswers(
        """
        {"mandateSanctionPasses": false, "mandatePepPasses": false, "pepHitSince": null}
        """);

    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(tuple(WARN, new Object[] {"mandate", true, false, false, false}));
  }

  @Test
  void warnsOnceWithBothLegsWhereTheMandatePepLegDiffers() {
    givenAmlServiceAnswers(
        """
        {"mandateSanctionPasses": true, "mandatePepPasses": true, "pepHitSince": null}
        """);

    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(tuple(WARN, new Object[] {"mandate", true, true, false, true}));
  }

  @Test
  void warnsOnceWhereBothMandateLegsDiffer() {
    givenAmlServiceAnswers(
        """
        {"mandateSanctionPasses": false, "mandatePepPasses": true, "pepHitSince": null}
        """);

    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(tuple(WARN, new Object[] {"mandate", true, false, false, true}));
  }

  @Test
  void logsOneInfoWithTheRedemptionWhereBothSidesIncludeThePepHitInTheTkfLevel() {
    givenAmlServiceAnswers(stateWithPepHitSince(TUESDAY_NOON.toString()));

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(tuple(INFO, new Object[] {"pepHitIncluded", REDEMPTION_ID, true, true}));
  }

  @Test
  void logsOneInfoWithTheRedemptionWhereNeitherSideIncludesThePepHitInTheTkfLevel() {
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(FRIDAY_NOON));

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(tuple(INFO, new Object[] {"pepHitIncluded", REDEMPTION_ID, true, false}));
  }

  @Test
  void readsAPepHitTimeGivenWithAnOffset() {
    givenAmlServiceAnswers(stateWithPepHitSince("2026-08-25T12:00:00+03:00"));

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));

    assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsExactly(INFO);
  }

  @Test
  void warnsOnceWithTheRedemptionWhereAmlServiceIncludesAPepHitItDatesBeforeTheTkfLevel() {
    givenAmlServiceAnswers(stateWithPepHitSince(TUESDAY_NOON.toString()));

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(FRIDAY_NOON));

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(
            tuple(
                WARN,
                new Object[] {
                  "pepHitIncluded", REDEMPTION_ID, THURSDAY_NIGHT, false, true, true, true
                }));
  }

  @Test
  void warnsOnceWithTheRedemptionWhereAmlServiceDatesNoPepHitThatWeInclude() {
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, ILoggingEvent::getArgumentArray)
        .containsExactly(
            tuple(
                WARN,
                new Object[] {
                  "pepHitIncluded", REDEMPTION_ID, THURSDAY_NIGHT, true, false, true, false
                }));
  }

  @Test
  void asksNothingWhereTheTkfLevelHasNoAssessmentTimeToIncludeAPepHitIn() {
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, new PersonRiskLevel(NOT_HIGH, null), Optional.of(WEDNESDAY_NOON));
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, new PersonRiskLevel(NOT_ASSESSED, null), Optional.of(WEDNESDAY_NOON));

    server.verify();
    assertThat(logAppender.list).isEmpty();
  }

  @Test
  void comparesARedemptionAtOnceOutsideATransaction() {
    assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(FRIDAY_NOON));

    server.verify();
    assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsExactly(INFO);
  }

  @Test
  void comparesARedemptionInATransactionOnlyOnceItCommits() {
    TransactionSynchronizationManager.initSynchronization();

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(FRIDAY_NOON));

    assertThat(logAppender.list).isEmpty();
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);
    var synchronizations = TransactionSynchronizationManager.getSynchronizations();
    assertThat(synchronizations).hasSize(1);
    synchronizations.forEach(TransactionSynchronization::afterCommit);

    server.verify();
    assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsExactly(INFO);
  }

  @Test
  void comparesNothingForARedemptionWhoseTransactionRollsBack() {
    TransactionSynchronizationManager.initSynchronization();

    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(FRIDAY_NOON));
    TransactionSynchronizationManager.getSynchronizations()
        .forEach(synchronization -> synchronization.afterCompletion(STATUS_ROLLED_BACK));

    server.verify();
    assertThat(logAppender.list).isEmpty();
  }

  @Test
  void warnsOnceWithoutFailingTheCommitWhenAmlServiceFailsAfterIt() {
    TransactionSynchronizationManager.initSynchronization();
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(FRIDAY_NOON));
    server.expect(once(), requestTo(STATES_URL)).andRespond(withServerError());

    assertThatCode(
            () ->
                TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit))
        .doesNotThrowAnyException();

    server.verify();
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, AmlServiceScreeningStateComparisonTest::check)
        .containsExactly(tuple(WARN, "pepHitIncluded"));
  }

  @Test
  void warnsOnceWithTheRedemptionAndGoesOnWhenAmlServiceTimesOut() {
    server
        .expect(once(), requestTo(STATES_URL))
        .andRespond(withException(new HttpTimeoutException("request timed out")));

    assertThatCode(
            () ->
                comparison.comparePepHitIncluded(
                    REDEMPTION_ID,
                    user,
                    NOT_HIGH_DECIDED_THURSDAY_NIGHT,
                    Optional.of(WEDNESDAY_NOON)))
        .doesNotThrowAnyException();

    server.verify();
    assertThat(logAppender.list)
        .extracting(
            ILoggingEvent::getLevel,
            AmlServiceScreeningStateComparisonTest::check,
            event -> event.getArgumentArray()[1],
            event -> event.getArgumentArray()[2])
        .containsExactly(tuple(WARN, "pepHitIncluded", REDEMPTION_ID, THURSDAY_NIGHT));
  }

  @ParameterizedTest
  @MethodSource("failingAmlServiceItself")
  void warnsOnceAndAsksNothingDuringTheQuietPeriodAfterAmlServiceItselfFailed(
      ResponseCreator failingAmlServiceItself) {
    server.expect(once(), requestTo(STATES_URL)).andRespond(failingAmlServiceItself);

    assertThatCode(() -> comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT))
        .doesNotThrowAnyException();
    clock.tick(29, SECONDS);
    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));

    server.verify();
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, AmlServiceScreeningStateComparisonTest::check)
        .containsExactly(tuple(WARN, "mandate"));
  }

  static Stream<Named<ResponseCreator>> failingAmlServiceItself() {
    return Stream.of(
        named("server error", withServerError()),
        named("unauthorized", withUnauthorizedRequest()),
        named(
            "redirect with a state in it",
            withStatus(FOUND).contentType(APPLICATION_JSON).body(SANCTION_PASSES_PEP_FAILS)),
        named("timeout", withException(new HttpTimeoutException("request timed out"))),
        named("success without a body", withSuccess()),
        named(
            "unreadable body", withSuccess("{\"mandateSanctionPasses\": true", APPLICATION_JSON)));
  }

  @Test
  void comparesAgainOnceTheQuietPeriodIsOver() {
    server.expect(once(), requestTo(STATES_URL)).andRespond(withServerError());
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);
    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    clock.tick(30, SECONDS);
    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    server.verify();
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, AmlServiceScreeningStateComparisonTest::check)
        .containsExactly(tuple(WARN, "mandate"), tuple(INFO, "mandate"));
  }

  @ParameterizedTest
  @MethodSource("failingOnlyThisPerson")
  void warnsOnceAndAsksAgainRightAwayAfterAFailureThatConcernsOnlyThisPerson(
      ResponseCreator failingOnlyThisPerson) {
    server.expect(once(), requestTo(STATES_URL)).andRespond(failingOnlyThisPerson);
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);

    assertThatCode(() -> comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT))
        .doesNotThrowAnyException();
    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    server.verify();
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, AmlServiceScreeningStateComparisonTest::check)
        .containsExactly(tuple(WARN, "mandate"), tuple(INFO, "mandate"));
  }

  static Stream<Named<ResponseCreator>> failingOnlyThisPerson() {
    return Stream.concat(
        Stream.of(named("bad request", withBadRequest())),
        Stream.of(
                "{}",
                "[]",
                "\"state\"",
                "{\"mandateSanctionPasses\": \"true\", \"mandatePepPasses\": false,"
                    + " \"pepHitSince\": null}",
                "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": null, \"pepHitSince\": null}",
                "{\"mandatePepPasses\": false, \"pepHitSince\": null}",
                "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": false}",
                "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": false, \"pepHitSince\": 1}",
                "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": false,"
                    + " \"pepHitSince\": \"now\"}",
                "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": false, \"pepHitSince\": \"\"}",
                "{\"mandateSanctionPasses\": true, \"mandatePepPasses\": false,"
                    + " \"pepHitSince\": \"   \"}")
            .map(body -> named(body, withSuccess(body, APPLICATION_JSON))));
  }

  @Test
  void warnsOnceAQuietPeriodAndSendsNoRequestWithoutAnApiToken() {
    var withoutApiToken = comparison("");
    withoutApiToken.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);
    withoutApiToken.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);
    comparison(null).compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);

    server.verify();
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel, AmlServiceScreeningStateComparisonTest::check)
        .containsExactly(tuple(WARN, "mandate"), tuple(WARN, "mandate"));
  }

  @Test
  void keepsThePersonsCodeNameAndUserIdOutOfTheLog() {
    givenAmlServiceAnswers(
        """
        {"mandateSanctionPasses": false, "mandatePepPasses": true, "pepHitSince": null}
        """);
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);
    givenAmlServiceAnswers(SANCTION_PASSES_PEP_FAILS);
    givenAmlServiceAnswers(stateWithPepHitSince(TUESDAY_NOON.toString()));
    server.expect(once(), requestTo(STATES_URL)).andRespond(withServerError());

    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);
    comparison.compareMandateGate(user, SANCTION_CLEAR_PEP_HIT);
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));
    comparison.comparePepHitIncluded(
        REDEMPTION_ID, user, NOT_HIGH_DECIDED_THURSDAY_NIGHT, Optional.of(WEDNESDAY_NOON));

    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getLevel)
        .containsExactly(WARN, INFO, WARN, INFO, WARN);
    assertThat(logAppender.list)
        .flatExtracting(event -> Arrays.asList(event.getArgumentArray()))
        .doesNotContain(PERSONAL_CODE, "Peeter", "Meeter", 7L);
    assertThat(logAppender.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .noneMatch(line -> line.contains(PERSONAL_CODE))
        .noneMatch(line -> line.contains("Peeter"))
        .noneMatch(line -> line.contains("Meeter"));
  }

  private void givenAmlServiceAnswers(String body) {
    server.expect(once(), requestTo(STATES_URL)).andRespond(withSuccess(body, APPLICATION_JSON));
  }

  private static String stateWithPepHitSince(String pepHitSince) {
    return """
        {"mandateSanctionPasses": true, "mandatePepPasses": false, "pepHitSince": "%s"}
        """
        .formatted(pepHitSince);
  }

  private static Object check(ILoggingEvent event) {
    return event.getArgumentArray()[0];
  }

  private AmlServiceScreeningStateComparison comparison(@Nullable String apiToken) {
    return new AmlServiceScreeningStateComparison(
        screeningStateRestClient,
        new AmlServiceProperties(
            BASE_URL,
            apiToken,
            ofSeconds(5),
            ofSeconds(60),
            ofSeconds(1),
            ofSeconds(2),
            ofSeconds(1),
            ofSeconds(3),
            ofSeconds(5),
            ofSeconds(118),
            ofSeconds(1),
            ofSeconds(2)),
        clock);
  }
}
