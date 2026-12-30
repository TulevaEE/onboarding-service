package ee.tuleva.onboarding.aml.risklevel;

import static ee.tuleva.onboarding.aml.MandateAmlGate.passesPep;
import static ee.tuleva.onboarding.aml.MandateAmlGate.passesSanction;
import static ee.tuleva.onboarding.aml.risklevel.EffectiveRiskLevels.QUIET_AFTER_AML_SERVICE_FAILED;
import static ee.tuleva.onboarding.aml.risklevel.EffectiveRiskLevels.reasonWithoutPersonalData;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import ee.tuleva.onboarding.aml.MandateAmlGate.RecentChecks;
import ee.tuleva.onboarding.aml.PersonRiskLevel;
import ee.tuleva.onboarding.aml.ScreeningStateComparison;
import ee.tuleva.onboarding.auth.principal.Person;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@RequiredArgsConstructor
class AmlServiceScreeningStateComparison implements ScreeningStateComparison {

  private static final String MANDATE = "mandate";
  private static final String PEP_HIT_INCLUDED = "pepHitIncluded";

  private final RestClient screeningStateRestClient;
  private final AmlServiceProperties properties;
  private final Clock clock;
  private volatile @Nullable Instant quietUntil;

  @Override
  public void compareMandateGate(final Person person, final RecentChecks checks) {
    compareUnlessQuiet(
        () -> {
          ScreeningState state = screeningState(person.getPersonalCode());
          boolean localSanction = passesSanction(checks);
          boolean localPep = passesPep(checks);
          if (localSanction == state.mandateSanctionPasses()
              && localPep == state.mandatePepPasses()) {
            log.info("Screening state matches aml-service: check={}", MANDATE);
          } else {
            log.warn(
                "Screening state differs from aml-service: check={}, localSanction={},"
                    + " amlServiceSanction={}, localPep={}, amlServicePep={}",
                MANDATE,
                localSanction,
                state.mandateSanctionPasses(),
                localPep,
                state.mandatePepPasses());
          }
        },
        error -> log.warn("Screening state comparison failed: check={}, error={}", MANDATE, error));
  }

  @Override
  public void comparePepHitIncluded(
      final UUID redemptionId,
      final Person person,
      final PersonRiskLevel level,
      final Optional<Instant> localPepHitAt) {
    Instant tkfAssessedAt = level.tkfAssessedAt();
    if (tkfAssessedAt == null) {
      return;
    }
    String personalCode = person.getPersonalCode();
    runAfterCommit(
        () ->
            compareUnlessQuiet(
                () -> {
                  Optional<Instant> amlServicePepHitAt = screeningState(personalCode).pepHitSince();
                  boolean local = localPepHitAt.filter(level::accountsForPepHitAt).isPresent();
                  boolean amlService =
                      amlServicePepHitAt.filter(level::accountsForPepHitAt).isPresent();
                  if (local == amlService) {
                    log.info(
                        "Screening state matches aml-service: check={}, redemptionId={},"
                            + " localPepHit={}, amlServicePepHit={}",
                        PEP_HIT_INCLUDED,
                        redemptionId,
                        localPepHitAt.isPresent(),
                        amlServicePepHitAt.isPresent());
                  } else {
                    log.warn(
                        "Screening state differs from aml-service: check={}, redemptionId={},"
                            + " tkfAssessedAt={}, local={}, amlService={}, localPepHit={},"
                            + " amlServicePepHit={}",
                        PEP_HIT_INCLUDED,
                        redemptionId,
                        tkfAssessedAt,
                        local,
                        amlService,
                        localPepHitAt.isPresent(),
                        amlServicePepHitAt.isPresent());
                  }
                },
                error ->
                    log.warn(
                        "Screening state comparison failed: check={}, redemptionId={},"
                            + " tkfAssessedAt={}, error={}",
                        PEP_HIT_INCLUDED,
                        redemptionId,
                        tkfAssessedAt,
                        error)));
  }

  private static void runAfterCommit(Runnable comparison) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              comparison.run();
            }
          });
    } else {
      comparison.run();
    }
  }

  private void compareUnlessQuiet(Runnable comparison, Consumer<String> warnOfFailure) {
    Instant askAgainAt = quietUntil;
    if (askAgainAt != null && clock.instant().isBefore(askAgainAt)) {
      return;
    }
    try {
      comparison.run();
    } catch (RuntimeException e) {
      if (!concernsOnlyThisPerson(e)) {
        quietUntil = clock.instant().plus(QUIET_AFTER_AML_SERVICE_FAILED);
      }
      warnOfFailure.accept(
          e instanceof ScreeningStateUnavailable unavailable
              ? unavailable.reason
              : reasonWithoutPersonalData(e));
    }
  }

  private static boolean concernsOnlyThisPerson(RuntimeException failure) {
    return failure instanceof UnusableScreeningState;
  }

  private ScreeningState screeningState(String personalCode) {
    String apiToken =
        properties
            .configuredApiToken()
            .orElseThrow(
                () ->
                    new ScreeningStateUnavailable(
                        "aml-service API token is not configured, sending no request"));
    return toScreeningState(
        screeningStateRestClient
            .post()
            .uri("/v1/screening-states/persons")
            .contentType(APPLICATION_JSON)
            .accept(APPLICATION_JSON)
            .headers(headers -> headers.setBearerAuth(apiToken))
            .body(new StateRequest(personalCode))
            .retrieve()
            .onStatus(
                status -> !status.is2xxSuccessful(),
                (request, response) -> {
                  int status = response.getStatusCode().value();
                  if (status == BAD_REQUEST.value()) {
                    throw new UnusableScreeningState(
                        "aml-service refused the personal code: status=" + status);
                  }
                  throw new ScreeningStateUnavailable(
                      "aml-service answered without a screening state: status=" + status);
                })
            .body(JsonNode.class));
  }

  private static ScreeningState toScreeningState(@Nullable JsonNode state) {
    if (state == null) {
      throw new ScreeningStateUnavailable("aml-service answered without a body");
    }
    JsonNode sanctionPasses = state.path("mandateSanctionPasses");
    JsonNode pepPasses = state.path("mandatePepPasses");
    JsonNode pepHitSince = state.path("pepHitSince");
    if (!sanctionPasses.isBoolean()
        || !pepPasses.isBoolean()
        || !(pepHitSince.isNull() || pepHitSince.isString())) {
      throw new UnusableScreeningState(
          "aml-service answered without mandateSanctionPasses, mandatePepPasses and pepHitSince");
    }
    return new ScreeningState(
        sanctionPasses.booleanValue(),
        pepPasses.booleanValue(),
        pepHitSince.isNull() ? Optional.empty() : Optional.of(toInstant(pepHitSince)));
  }

  private static Instant toInstant(JsonNode pepHitSince) {
    if (pepHitSince.stringValue().isBlank()) {
      throw new UnusableScreeningState("aml-service answered an unreadable pepHitSince");
    }
    try {
      return JsonMapper.shared().treeToValue(pepHitSince, Instant.class);
    } catch (JacksonException e) {
      throw new UnusableScreeningState("aml-service answered an unreadable pepHitSince");
    }
  }

  record StateRequest(String personalCode) {}

  private record ScreeningState(
      boolean mandateSanctionPasses, boolean mandatePepPasses, Optional<Instant> pepHitSince) {}

  private static class ScreeningStateUnavailable extends RuntimeException {

    private final String reason;

    private ScreeningStateUnavailable(String reason) {
      super(reason);
      this.reason = reason;
    }
  }

  private static final class UnusableScreeningState extends ScreeningStateUnavailable {

    private UnusableScreeningState(String reason) {
      super(reason);
    }
  }
}
