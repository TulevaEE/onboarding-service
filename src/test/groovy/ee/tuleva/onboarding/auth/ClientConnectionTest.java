package ee.tuleva.onboarding.auth;

import static ch.qos.logback.classic.Level.WARN;
import static ee.tuleva.onboarding.auth.ClientOrigin.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class ClientConnectionTest {

  private static final String WORKER_SECRET = "test-worker-secret";
  private static final String WORKER_ADDRESS = "192.0.2.10";
  private static final String VISITOR_ADDRESS = "203.0.113.7";

  private final ClientConnection clientConnection =
      new ClientConnection(new CloudflareProperties(WORKER_SECRET));
  private final MockHttpServletRequest request = new MockHttpServletRequest();
  private final Logger logger = (Logger) LoggerFactory.getLogger(ClientConnection.class);
  private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

  @BeforeEach
  void attachLogAppender() {
    logAppender.start();
    logger.addAppender(logAppender);
  }

  @AfterEach
  void clearRequestContext() {
    RequestContextHolder.resetRequestAttributes();
    logger.detachAppender(logAppender);
  }

  private void bindRequest() {
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
  }

  private void sentThroughTheWorker(String secret, String visitorAddress, String visitorCountry) {
    request.setRemoteAddr(WORKER_ADDRESS);
    request.addHeader("X-Tuleva-Worker-Secret", secret);
    request.addHeader("X-Tuleva-Client-IP", visitorAddress);
    request.addHeader("X-Tuleva-Client-Country", visitorCountry);
  }

  @Test
  void readsTheAddressAndBrowserOfTheCurrentRequest() {
    request.setRemoteAddr("81.90.100.5");
    request.addHeader("User-Agent", "Mozilla/5.0 (iPhone)");
    bindRequest();

    assertThat(clientConnection.origin())
        .isEqualTo(new ClientOrigin("81.90.100.5", null, "Mozilla/5.0 (iPhone)"));
  }

  @Test
  void isEmptyOutsideOfARequest() {
    assertThat(clientConnection.origin()).isEqualTo(UNKNOWN);
  }

  @Test
  void isEmptyWhenTheRequestCarriesNoBrowser() {
    request.setRemoteAddr("81.90.100.5");
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin("81.90.100.5", null, null));
  }

  @Test
  void keepsAnOverlongBrowserStringToATwoHundredCharacterBudget() {
    request.setRemoteAddr("81.90.100.5");
    request.addHeader("User-Agent", "u".repeat(500));
    bindRequest();

    assertThat(clientConnection.origin())
        .isEqualTo(new ClientOrigin("81.90.100.5", null, "u".repeat(200)));
  }

  @Test
  void takesTheVisitorsAddressAndCountryFromARequestCarryingTheWorkerSecret() {
    sentThroughTheWorker(WORKER_SECRET, VISITOR_ADDRESS, "EE");
    request.addHeader("User-Agent", "Mozilla/5.0 (iPhone)");
    bindRequest();

    assertThat(clientConnection.origin())
        .isEqualTo(new ClientOrigin(VISITOR_ADDRESS, "EE", "Mozilla/5.0 (iPhone)"));
  }

  @Test
  void storesACompressedIpv6VisitorAddressAsTheWorkerSentIt() {
    sentThroughTheWorker(WORKER_SECRET, "2001:db8::7", "EE");
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin("2001:db8::7", "EE", null));
  }

  @Test
  void ignoresTheVisitorHeadersOfARequestWithAWrongWorkerSecret() {
    sentThroughTheWorker("forged-secret", VISITOR_ADDRESS, "EE");
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin(WORKER_ADDRESS, null, null));
  }

  @Test
  void ignoresTheVisitorHeadersOfARequestWithoutTheWorkerSecret() {
    request.setRemoteAddr(WORKER_ADDRESS);
    request.addHeader("X-Tuleva-Client-IP", VISITOR_ADDRESS);
    request.addHeader("X-Tuleva-Client-Country", "EE");
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin(WORKER_ADDRESS, null, null));
  }

  @Test
  void ignoresTheVisitorHeadersWhenNoWorkerSecretIsConfigured() {
    var withoutASecret = new ClientConnection(new CloudflareProperties(null));
    sentThroughTheWorker(WORKER_SECRET, VISITOR_ADDRESS, "EE");
    bindRequest();

    assertThat(withoutASecret.origin()).isEqualTo(new ClientOrigin(WORKER_ADDRESS, null, null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"test-worker-secret\n", " test-worker-secret ", "\ttest-worker-secret"})
  void trustsTheVisitorHeadersWhenTheConfiguredWorkerSecretCarriesStrayWhitespace(
      String configuredSecret) {
    var withAPastedSecret = new ClientConnection(new CloudflareProperties(configuredSecret));
    sentThroughTheWorker(WORKER_SECRET, VISITOR_ADDRESS, "EE");
    bindRequest();

    assertThat(withAPastedSecret.origin()).isEqualTo(new ClientOrigin(VISITOR_ADDRESS, "EE", null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "\n"})
  void ignoresTheVisitorHeadersWhenTheConfiguredWorkerSecretIsBlankEvenIfTheRequestSendsABlank(
      String blankSecret) {
    var withABlankSecret = new ClientConnection(new CloudflareProperties(blankSecret));
    sentThroughTheWorker("", VISITOR_ADDRESS, "EE");
    bindRequest();

    assertThat(withABlankSecret.origin()).isEqualTo(new ClientOrigin(WORKER_ADDRESS, null, null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"visitor.example.com", "203.0.113.7, 198.51.100.1", ""})
  void recordsNoAddressRatherThanTheWorkersWhenTheWorkerSendsSomethingOtherThanAnIpLiteral(
      String visitorAddress) {
    sentThroughTheWorker(WORKER_SECRET, visitorAddress, "EE");
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin(null, "EE", null));
  }

  @Test
  void recordsNoAddressRatherThanTheWorkersWhenTheWorkerSendsNoVisitorAddress() {
    request.setRemoteAddr(WORKER_ADDRESS);
    request.addHeader("X-Tuleva-Worker-Secret", WORKER_SECRET);
    request.addHeader("X-Tuleva-Client-Country", "EE");
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin(null, "EE", null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"XX", "T1"})
  void keepsCloudflaresUnknownAndTorCountryCodesAsTheyAre(String cloudflareCountry) {
    sentThroughTheWorker(WORKER_SECRET, VISITOR_ADDRESS, cloudflareCountry);
    bindRequest();

    assertThat(clientConnection.origin())
        .isEqualTo(new ClientOrigin(VISITOR_ADDRESS, cloudflareCountry, null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"ee", "EST", "E", "", "E-"})
  void omitsACountryThatIsNotTwoUppercaseLettersOrDigits(String visitorCountry) {
    sentThroughTheWorker(WORKER_SECRET, VISITOR_ADDRESS, visitorCountry);
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin(VISITOR_ADDRESS, null, null));
  }

  @Test
  void omitsTheCountryWhenTheWorkerSendsNone() {
    request.setRemoteAddr(WORKER_ADDRESS);
    request.addHeader("X-Tuleva-Worker-Secret", WORKER_SECRET);
    request.addHeader("X-Tuleva-Client-IP", VISITOR_ADDRESS);
    bindRequest();

    assertThat(clientConnection.origin()).isEqualTo(new ClientOrigin(VISITOR_ADDRESS, null, null));
  }

  @Test
  void warnsOnceOfAWrongWorkerSecret() {
    request.setRequestURI("/v1/me");
    sentThroughTheWorker("forged-secret", VISITOR_ADDRESS, "EE");
    bindRequest();

    clientConnection.origin();

    assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsExactly(WARN);
  }

  @Test
  void warnsOfNothingForTheRightWorkerSecret() {
    sentThroughTheWorker(WORKER_SECRET, VISITOR_ADDRESS, "EE");
    bindRequest();

    clientConnection.origin();

    assertThat(logAppender.list).isEmpty();
  }

  @Test
  void warnsOfNothingForARequestWithoutTheWorkerSecret() {
    request.setRemoteAddr(WORKER_ADDRESS);
    request.addHeader("X-Tuleva-Client-IP", VISITOR_ADDRESS);
    bindRequest();

    clientConnection.origin();

    assertThat(logAppender.list).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = " ")
  void warnsOfNothingWhenNoWorkerSecretIsConfigured(String configuredSecret) {
    var withoutASecret = new ClientConnection(new CloudflareProperties(configuredSecret));
    sentThroughTheWorker("forged-secret", VISITOR_ADDRESS, "EE");
    bindRequest();

    withoutASecret.origin();

    assertThat(logAppender.list).isEmpty();
  }
}
