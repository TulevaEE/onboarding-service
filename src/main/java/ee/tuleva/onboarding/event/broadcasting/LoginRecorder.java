package ee.tuleva.onboarding.event.broadcasting;

import static ee.tuleva.onboarding.event.TrackableEventType.LOGIN;
import static ee.tuleva.onboarding.event.broadcasting.LoginRecordingConfiguration.LOGIN_RECORDING_EXECUTOR;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.auth.SecurityContextRunner;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.conversion.ConversionDecorator;
import ee.tuleva.onboarding.conversion.UserConversionService;
import ee.tuleva.onboarding.event.PillarActivations;
import ee.tuleva.onboarding.event.TrackableEvent;
import ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class LoginRecorder {

  private final ApplicationEventPublisher eventPublisher;
  private final UserConversionService conversionService;
  private final PillarActivations pillarActivations;
  private final ConversionDecorator conversionDecorator;
  private final SecurityContextRunner securityContextRunner;
  private final SecondPillarPaymentRateService secondPillarPaymentRateService;

  @Async(LOGIN_RECORDING_EXECUTOR)
  public void record(
      AuthenticatedPerson person,
      String accessToken,
      Map<String, @Nullable Object> login,
      ClientOrigin origin) {
    Map<String, @Nullable Object> data = new HashMap<>(login);
    securityContextRunner.runAs(
        person,
        accessToken,
        () -> {
          addConversionIfRegistryAnswers(data, person);
          eventPublisher.publishEvent(new TrackableEvent(person, LOGIN, data, origin));
        });
  }

  private void addConversionIfRegistryAnswers(
      Map<String, @Nullable Object> data, AuthenticatedPerson person) {
    try {
      var conversion = conversionService.getConversion(person);
      var pillarActivation = pillarActivations.forPerson(person);
      var paymentRates = secondPillarPaymentRateService.getPaymentRates(person);
      conversionDecorator.addConversionMetadata(
          data,
          conversion,
          pillarActivation.secondPillarActive(),
          pillarActivation.thirdPillarActive(),
          person,
          paymentRates);
    } catch (RuntimeException e) {
      log.error("Login recorded without conversion data: userId={}", person.getUserId(), e);
    }
  }
}
