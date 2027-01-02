package ee.tuleva.onboarding.event.broadcasting;

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember;
import static ee.tuleva.onboarding.auth.AuthenticationTokensFixture.sampleAuthenticationTokens;
import static ee.tuleva.onboarding.auth.GrantType.SMART_ID;
import static ee.tuleva.onboarding.conversion.ConversionResponseFixture.fullyConverted;
import static ee.tuleva.onboarding.event.TrackableEventType.LOGIN;
import static ee.tuleva.onboarding.paymentrate.PaymentRatesFixture.samplePaymentRates;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.CloudflareProperties;
import ee.tuleva.onboarding.auth.SecurityContextRunner;
import ee.tuleva.onboarding.auth.event.AfterTokenGrantedEvent;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.config.AsyncConfiguration;
import ee.tuleva.onboarding.conversion.ConversionDecorator;
import ee.tuleva.onboarding.conversion.UserConversionService;
import ee.tuleva.onboarding.event.PillarActivation;
import ee.tuleva.onboarding.event.PillarActivations;
import ee.tuleva.onboarding.event.TrackableEvent;
import ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Timeout(20)
class LoginRecorderTest {

  private final AuthenticatedPerson person = sampleAuthenticatedPersonAndMember().build();
  private final UserConversionService conversionService = mock(UserConversionService.class);
  private final PillarActivations pillarActivations = mock(PillarActivations.class);
  private final SecondPillarPaymentRateService paymentRateService =
      mock(SecondPillarPaymentRateService.class);
  private final SecurityContextRunner securityContextRunner = mock(SecurityContextRunner.class);

  private final List<Thread> registryReads = new CopyOnWriteArrayList<>();
  private final CountDownLatch registryAnswers = new CountDownLatch(1);

  private AnnotationConfigApplicationContext context;
  private RecordedLogins recordedLogins;

  @BeforeEach
  void startContext() {
    willAnswer(
            invocation -> {
              invocation.getArgument(2, Runnable.class).run();
              return null;
            })
        .given(securityContextRunner)
        .runAs(any(AuthenticatedPerson.class), any(String.class), any(Runnable.class));
    given(pillarActivations.forPerson(person)).willReturn(new PillarActivation(true, true));
    given(paymentRateService.getPaymentRates(person)).willReturn(samplePaymentRates());

    context = new AnnotationConfigApplicationContext();
    TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context, "async.enabled=true");
    context.registerBean(UserConversionService.class, () -> conversionService);
    context.registerBean(PillarActivations.class, () -> pillarActivations);
    context.registerBean(SecondPillarPaymentRateService.class, () -> paymentRateService);
    context.registerBean(SecurityContextRunner.class, () -> securityContextRunner);
    context.registerBean(
        ClientConnection.class, () -> new ClientConnection(new CloudflareProperties(null)));
    context.register(
        AsyncConfiguration.class,
        LoginRecordingConfiguration.class,
        ConversionDecorator.class,
        LoginRecorder.class,
        LoginEventBroadcaster.class,
        RecordedLogins.class);
    context.refresh();
    recordedLogins = context.getBean(RecordedLogins.class);
  }

  @AfterEach
  void stopContext() {
    registryAnswers.countDown();
    RequestContextHolder.resetRequestAttributes();
    context.close();
  }

  @Test
  void aLoginMakesNoRegistryReadsOnTheRequestThread() throws Exception {
    registryAnswersOnlyAfterTheLoginHasReturned();

    logIn();
    registryAnswers.countDown();

    recordedLogins.next();
    assertThat(registryReads).hasSize(1).doesNotContain(Thread.currentThread());
  }

  @Test
  void theRecordedLoginKeepsTheAddressTheRequestCameFromAndTheConversionFlags() throws Exception {
    given(conversionService.getConversion(person)).willReturn(fullyConverted());
    requestFrom("192.0.2.7");

    logIn();
    RequestContextHolder.resetRequestAttributes();

    assertThat(recordedLogins.next().getData())
        .containsEntry("method", SMART_ID)
        .containsEntry("ipAddress", "192.0.2.7")
        .containsEntry("isSecondPillarFullyConverted", true);
  }

  @Test
  void aLoginIsStillRecordedWhenTheRegistryDoesNotAnswer() throws Exception {
    given(conversionService.getConversion(person))
        .willThrow(new IllegalStateException("registry unavailable"));
    requestFrom("192.0.2.7");

    logIn();

    assertThat(recordedLogins.next().getData())
        .containsEntry("method", SMART_ID)
        .containsEntry("ipAddress", "192.0.2.7")
        .doesNotContainKey("isSecondPillarFullyConverted");
  }

  @Test
  void aLoginBeyondTheRecordingLimitIsRecordedOnItsOwnRequestThread() throws Exception {
    Thread requestThread = Thread.currentThread();
    willAnswer(
            invocation -> {
              registryReads.add(Thread.currentThread());
              if (Thread.currentThread() != requestThread) {
                registryAnswers.await();
              }
              return fullyConverted();
            })
        .given(conversionService)
        .getConversion(person);

    int limit = LoginRecordingConfiguration.LOGINS_RECORDED_AT_ONCE;
    IntStream.rangeClosed(1, limit + 1).forEach(login -> logIn());

    assertThat(registryReads).contains(requestThread);
    registryAnswers.countDown();
    for (int login = 1; login <= limit + 1; login++) {
      assertThat(recordedLogins.next().getType()).isEqualTo(LOGIN);
    }
  }

  @Test
  void aLoginBeingRecordedAtShutdownIsStillRecorded() throws Exception {
    registryAnswersOnlyAfterTheLoginHasReturned();
    logIn();

    Thread shutdown = Thread.ofPlatform().start(context::close);
    registryAnswers.countDown();
    shutdown.join();

    assertThat(recordedLogins.events).hasSize(1);
  }

  private void registryAnswersOnlyAfterTheLoginHasReturned() {
    willAnswer(
            invocation -> {
              registryReads.add(Thread.currentThread());
              registryAnswers.await();
              return fullyConverted();
            })
        .given(conversionService)
        .getConversion(person);
  }

  private void logIn() {
    context.publishEvent(
        new AfterTokenGrantedEvent(this, person, SMART_ID, sampleAuthenticationTokens()));
  }

  private static void requestFrom(String address) {
    var request = new MockHttpServletRequest();
    request.setRemoteAddr(address);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }

  static class RecordedLogins {

    private final BlockingQueue<TrackableEvent> events = new LinkedBlockingQueue<>();

    @EventListener
    void onTrackableEvent(TrackableEvent event) {
      events.add(event);
    }

    TrackableEvent next() throws InterruptedException {
      TrackableEvent event = events.poll(10, SECONDS);
      assertThat(event).isNotNull();
      return event;
    }
  }
}
