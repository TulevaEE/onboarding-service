package ee.tuleva.onboarding.investment.report.publishing.wordpress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Named.named;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.LeftUnchanged;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.LinkUnknown;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.NotLinked;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.PageUpdateFailed.Refused;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.UploadFailed.MayBeStored;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.UploadFailed.NothingStored;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.UploadFailed.Stored;
import ee.tuleva.onboarding.investment.report.publishing.wordpress.WordPressMediaClient.UploadResult;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class WordPressMediaClientTest {

  private static final BooleanSupplier LOCK_HELD = () -> true;
  private static final Supplier<List<String>> NOTHING_REFUSES = List::of;
  private static final String NEWER_REPORT_LINKED =
      "Fund page already links a newer report: fund=TUK00, linked=2026-04, publishing=2026-03";

  private WordPressMediaClient client;
  private MockRestServiceServer server;
  private final ObjectMapper objectMapper = new ObjectMapper();

  @BeforeEach
  void setUp() {
    var builder = RestClient.builder().baseUrl("https://tuleva.ee/wp-json/wp/v2");
    server = MockRestServiceServer.bindTo(builder).build();
    var configuration = new WordPressConfiguration(Duration.ofMillis(1));
    client =
        new WordPressMediaClient(
            builder.build(),
            configuration.retryingTransientFailures(),
            configuration.retryingRequestsThatNeverReachedWordPress(),
            List.of());
  }

  @Test
  void uploadReturnAttachmentIdAndSourceUrl() throws Exception {
    var responseBody =
        objectMapper.writeValueAsString(
            Map.of(
                "id",
                42,
                "source_url",
                "https://tuleva.ee/wp-content/uploads/2026/04/test-report.pdf"));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andExpect(content().contentType(MediaType.APPLICATION_PDF))
        .andExpect(header("Content-Disposition", "attachment; filename=\"test.pdf\""))
        .andRespond(withSuccess(responseBody, MediaType.APPLICATION_JSON));

    var result = client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46});

    assertThat(result.attachmentId()).isEqualTo(42);
    assertThat(result.sourceUrl())
        .isEqualTo("https://tuleva.ee/wp-content/uploads/2026/04/test-report.pdf");
    server.verify();
  }

  @Test
  void uploadRejectsInvalidSourceUrl() throws Exception {
    var responseBody =
        objectMapper.writeValueAsString(
            Map.of("id", 42, "source_url", "https://evil.com/malicious.pdf"));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andRespond(withSuccess(responseBody, MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.upload("test.pdf", new byte[] {1}))
        .isInstanceOfSatisfying(
            Stored.class, stored -> assertThat(stored.attachmentId()).isEqualTo(42));
  }

  @Test
  void uploadRejectsMissingAttachmentId() throws Exception {
    var responseBody =
        objectMapper.writeValueAsString(
            Map.of("source_url", "https://tuleva.ee/wp-content/uploads/2026/04/test.pdf"));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andRespond(withSuccess(responseBody, MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.upload("test.pdf", new byte[] {1}))
        .isInstanceOf(MayBeStored.class);
  }

  @Test
  void aCorrectedReportIsUploadedRatherThanTheFileOfTheSameNameReused() throws Exception {
    var corrected =
        objectMapper.writeValueAsString(
            Map.of(
                "id", 43, "source_url", "https://tuleva.ee/wp-content/uploads/2026/04/test-1.pdf"));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(withSuccess(corrected, MediaType.APPLICATION_JSON));

    var result = client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46});

    assertThat(result)
        .isEqualTo(new UploadResult(43, "https://tuleva.ee/wp-content/uploads/2026/04/test-1.pdf"));
    server.verify();
  }

  @ParameterizedTest
  @MethodSource("failuresBeforeTheRequestReachedWordPress")
  void anUploadThatNeverReachedWordPressIsRetried(IOException failure) throws Exception {
    var responseBody =
        objectMapper.writeValueAsString(
            Map.of(
                "id", 42, "source_url", "https://tuleva.ee/wp-content/uploads/2026/04/test.pdf"));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(failingWith(failure));
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(withSuccess(responseBody, MediaType.APPLICATION_JSON));

    var result = client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46});

    assertThat(result)
        .isEqualTo(new UploadResult(42, "https://tuleva.ee/wp-content/uploads/2026/04/test.pdf"));
    server.verify();
  }

  static Stream<Named<IOException>> failuresBeforeTheRequestReachedWordPress() {
    return Stream.of(
        named("connection refused", connectException(new ClosedChannelException())),
        named("host not resolved", connectException(new UnresolvedAddressException())),
        named("connect timed out", connectTimeout()));
  }

  private static IOException connectException(Throwable cause) {
    var refused = new ConnectException();
    refused.initCause(cause);
    return refused;
  }

  private static IOException connectTimeout() {
    var timedOut = new HttpConnectTimeoutException("HTTP connect timed out");
    timedOut.initCause(new ConnectException("HTTP connect timed out"));
    return timedOut;
  }

  @Test
  void anUploadThatTimedOutWaitingForWordPressIsNotRetriedSinceWordPressMayHaveStoredIt() {
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(failingWith(new HttpTimeoutException("request timed out")));

    assertThatThrownBy(() -> client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46}))
        .isInstanceOfSatisfying(
            MayBeStored.class,
            mayBeStored ->
                assertThat(mayBeStored).hasCauseInstanceOf(ResourceAccessException.class));
    server.verify();
  }

  @Test
  void anUploadThatNeverConnectsStoresNothing() {
    server
        .expect(ExpectedCount.times(3), requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(failingWith(connectException(new ClosedChannelException())));

    assertThatThrownBy(() -> client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46}))
        .isInstanceOfSatisfying(
            NothingStored.class,
            nothingStored ->
                assertThat(nothingStored.failedBecause()).isEqualTo("ClosedChannelException"));
    server.verify();
  }

  @Test
  void anUploadWordPressRefusedMayStillHaveBeenStoredByItsHooks() {
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(withStatus(HttpStatus.PAYLOAD_TOO_LARGE));

    assertThatThrownBy(() -> client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46}))
        .isInstanceOf(MayBeStored.class);
    server.verify();
  }

  @Test
  void anUploadWordPressAnsweredWithAServerErrorIsNotRetriedSinceItMayHaveStoredIt() {
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/media"))
        .andExpect(method(POST))
        .andRespond(withServerError());

    assertThatThrownBy(() -> client.upload("test.pdf", new byte[] {0x25, 0x50, 0x44, 0x46}))
        .isInstanceOfSatisfying(
            MayBeStored.class,
            mayBeStored ->
                assertThat(mayBeStored).hasCauseInstanceOf(HttpServerErrorException.class));
    server.verify();
  }

  @Test
  void aPageLookupThatTimedOutIsRetriedSinceReadingAgainChangesNothing() throws Exception {
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=test-page"))
        .andRespond(failingWith(new HttpTimeoutException("request timed out")));
    expectPageLookupAndUpdate(pageWithStoredReportFile(42));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void aPageUpdateIsNotSentOnceThePublishLockIsLostAndThePageIsLeftUnchanged() throws Exception {
    expectPageLookup();

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, () -> false, NOTHING_REFUSES))
        .isInstanceOf(LeftUnchanged.class);
    server.verify();
  }

  @Test
  void aPageThatLinksANewerReportIsNotUpdatedAndIsLeftAsItWas() throws Exception {
    expectPageLookup();

    assertThatThrownBy(
            () ->
                client.updateAcfReportField(
                    "test-page", 42, LOCK_HELD, () -> List.of(NEWER_REPORT_LINKED)))
        .isInstanceOfSatisfying(
            Refused.class,
            refused ->
                assertThat(refused.reasonsNotToRepoint()).containsExactly(NEWER_REPORT_LINKED));
    server.verify();
  }

  @Test
  void aNewerReportLinkedByHandWhileAnUpdateWentUnansweredIsNotOverwrittenByTheRetry()
      throws Exception {
    expectPageLookup();
    expectPost().andRespond(failingWith(new HttpTimeoutException("request timed out")));
    var checks = new AtomicInteger();

    assertThatThrownBy(
            () ->
                client.updateAcfReportField(
                    "test-page",
                    42,
                    LOCK_HELD,
                    () -> checks.incrementAndGet() == 1 ? List.of() : List.of(NEWER_REPORT_LINKED)))
        .isInstanceOfSatisfying(
            LinkUnknown.class,
            unknown -> {
              assertThat(unknown.reasonsNotToRepoint()).containsExactly(NEWER_REPORT_LINKED);
              assertThat(unknown.getCause().getSuppressed())
                  .singleElement()
                  .isInstanceOf(ResourceAccessException.class);
            });
    assertThat(checks).hasValue(2);
    server.verify();
  }

  @Test
  void aRetryWhosePageStillLinksNoNewerReportIsSent() throws Exception {
    expectPageLookup();
    expectPost().andRespond(failingWith(new HttpTimeoutException("request timed out")));
    expectPost()
        .andRespond(
            withSuccess(
                objectMapper.writeValueAsString(pageWithStoredReportFile(42)),
                MediaType.APPLICATION_JSON));
    var checks = new AtomicInteger();

    client.updateAcfReportField(
        "test-page",
        42,
        LOCK_HELD,
        () -> {
          checks.incrementAndGet();
          return List.of();
        });

    assertThat(checks).hasValue(2);
    server.verify();
  }

  @Test
  void anAnsweredUpdateThePageShowsLinkedIsDone() throws Exception {
    expectPageLookupAndAnUnreadableUpdateResponse();
    expectReadBack(pageWithStoredReportFile(42));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void anAnsweredUpdateThePageDoesNotShowIsNotLinked() throws Exception {
    expectPageLookup();
    expectPost().andRespond(withStatus(HttpStatus.BAD_REQUEST));
    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOfSatisfying(
            NotLinked.class,
            notLinked -> assertThat(notLinked).hasCauseInstanceOf(HttpClientErrorException.class));
    server.verify();
  }

  @Test
  void anAnsweredUpdateWhosePageCannotBeReadBackIsUnknown() throws Exception {
    expectPageLookupAndAnUnreadableUpdateResponse();
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=test-page"))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(LinkUnknown.class);
    server.verify();
  }

  @Test
  void anUnansweredUpdateThePageShowsLinkedIsDone() throws Exception {
    expectPageLookup();
    expectPost(ExpectedCount.times(3))
        .andRespond(failingWith(new HttpTimeoutException("request timed out")));
    expectReadBack(pageWithStoredReportFile(42));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void anUnansweredUpdateThePageDoesNotShowYetIsUnknownSinceWordPressMayStillSaveIt()
      throws Exception {
    expectPageLookup();
    expectPost(ExpectedCount.times(3))
        .andRespond(failingWith(new HttpTimeoutException("request timed out")));
    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOfSatisfying(
            LinkUnknown.class,
            unknown -> assertThat(unknown).hasCauseInstanceOf(ResourceAccessException.class));
    server.verify();
  }

  @Test
  void aRetryRefusedForTheLockAfterAnUnansweredAttemptIsUnknownAndKeepsThatAttemptsFailure()
      throws Exception {
    expectPageLookup();
    expectPost().andRespond(failingWith(new HttpTimeoutException("request timed out")));
    expectReadBack(pageWithStoredReportFile(41));
    var lockChecks = new AtomicInteger();

    assertThatThrownBy(
            () ->
                client.updateAcfReportField(
                    "test-page", 42, () -> lockChecks.incrementAndGet() == 1, NOTHING_REFUSES))
        .isInstanceOfSatisfying(
            LinkUnknown.class,
            unknown -> {
              assertThat(unknown).hasCauseInstanceOf(PublishLockLost.class);
              assertThat(unknown.getCause().getSuppressed())
                  .singleElement()
                  .isInstanceOf(ResourceAccessException.class);
            });
    assertThat(lockChecks).hasValue(2);
    server.verify();
  }

  @Test
  void aGatewayTimeoutThenAPageThatDoesNotShowTheUploadIsUnknownSinceWordPressMayStillSaveIt()
      throws Exception {
    expectPageLookup();
    expectPost(ExpectedCount.times(3)).andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT));
    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOfSatisfying(
            LinkUnknown.class,
            unknown -> assertThat(unknown).hasCauseInstanceOf(HttpServerErrorException.class));
    server.verify();
  }

  @Test
  void aGatewayTimeoutThenALostLockIsUnknownAndKeepsTheGatewayTimeout() throws Exception {
    expectPageLookup();
    expectPost().andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT));
    expectReadBack(pageWithStoredReportFile(41));
    var lockChecks = new AtomicInteger();

    assertThatThrownBy(
            () ->
                client.updateAcfReportField(
                    "test-page", 42, () -> lockChecks.incrementAndGet() == 1, NOTHING_REFUSES))
        .isInstanceOfSatisfying(
            LinkUnknown.class,
            unknown -> {
              assertThat(unknown).hasCauseInstanceOf(PublishLockLost.class);
              assertThat(unknown.getCause().getSuppressed())
                  .singleElement()
                  .isInstanceOf(HttpServerErrorException.class);
            });
    server.verify();
  }

  @Test
  void aTimedOutUpdateWhoseRetryReturnsUnstoredAcfIsUnknownNotUnlinked() throws Exception {
    expectPageLookup();
    expectPost().andRespond(failingWith(new HttpTimeoutException("request timed out")));
    expectPost()
        .andRespond(
            withSuccess(
                objectMapper.writeValueAsString(pageWithStoredReportFile(41)),
                MediaType.APPLICATION_JSON));
    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(LinkUnknown.class);
    server.verify();
  }

  private void expectPageLookup() throws Exception {
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=test-page"))
        .andRespond(
            withSuccess(
                objectMapper.writeValueAsString(List.of(Map.of("id", 123))),
                MediaType.APPLICATION_JSON));
  }

  private ResponseActions expectPost() {
    return expectPost(ExpectedCount.once());
  }

  private ResponseActions expectPost(ExpectedCount count) {
    return server
        .expect(count, requestTo("https://tuleva.ee/wp-json/wp/v2/pages/123"))
        .andExpect(method(POST));
  }

  private void expectPageLookupAndAnUnreadableUpdateResponse() throws Exception {
    expectPageLookup();
    expectPost().andRespond(withSuccess("{\"id\": 123, \"acf\":", MediaType.APPLICATION_JSON));
  }

  private void expectReadBack(Map<String, Object> page) throws Exception {
    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=test-page"))
        .andRespond(
            withSuccess(
                objectMapper.writeValueAsString(List.of(page)), MediaType.APPLICATION_JSON));
  }

  private static ResponseCreator failingWith(IOException failure) {
    return request -> {
      throw failure;
    };
  }

  @Test
  void updateAcfReportFieldFindsPageAndUpdates() throws Exception {
    expectPageLookupAndUpdate(pageWithStoredReportFile(42));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void updateAcfReportFieldAcceptsAttachmentIdReturnedAsString() throws Exception {
    expectPageLookupAndUpdate(pageWithStoredReportFile("42"));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void updateAcfReportFieldAcceptsAttachmentIdReturnedAsDecimalNumber() throws Exception {
    expectPageLookupAndUpdate(pageWithStoredReportFile(42.0));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void updateAcfReportFieldAcceptsAttachmentIdNestedInAttachmentObject() throws Exception {
    expectPageLookupAndUpdate(
        pageWithStoredReportFile(
            Map.of("ID", 42, "url", "https://tuleva.ee/wp-content/uploads/2026/04/test.pdf")));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void updateAcfReportFieldAcceptsAttachmentIdNestedInAttachmentArray() throws Exception {
    expectPageLookupAndUpdate(pageWithStoredReportFile(List.of(Map.of("id", 42))));

    client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES);

    server.verify();
  }

  @Test
  void updateAcfReportFieldThrowsWhenAcfSilentlyDroppedTheWrite() throws Exception {
    expectPageLookupAndUpdate(Map.of("id", 123));

    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(NotLinked.class);

    server.verify();
  }

  @Test
  void updateAcfReportFieldThrowsWhenAcfReportFieldIsEmpty() throws Exception {
    expectPageLookupAndUpdate(pageWithStoredReportFile(""));

    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(NotLinked.class);

    server.verify();
  }

  @Test
  void updateAcfReportFieldThrowsWhenAcfHoldsADifferentAttachment() throws Exception {
    expectPageLookupAndUpdate(pageWithStoredReportFile(41));

    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(NotLinked.class);

    server.verify();
  }

  @Test
  void updateAcfReportFieldThrowsWhenAttachmentObjectCarriesNoAttachmentId() throws Exception {
    expectPageLookupAndUpdate(
        pageWithStoredReportFile(
            Map.of("url", "https://tuleva.ee/wp-content/uploads/2026/04/test.pdf")));

    expectReadBack(pageWithStoredReportFile(41));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(NotLinked.class);

    server.verify();
  }

  @Test
  void updateAcfReportFieldThrowsWhenSlugAmbiguous() throws Exception {
    var pagesResponse =
        objectMapper.writeValueAsString(
            List.of(
                Map.of("id", 123, "slug", "test-page"), Map.of("id", 124, "slug", "test-page")));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=test-page"))
        .andRespond(withSuccess(pagesResponse, MediaType.APPLICATION_JSON));

    assertThatThrownBy(
            () -> client.updateAcfReportField("test-page", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void updateAcfReportFieldThrowsWhenPageNotFound() throws Exception {
    var emptyResponse = objectMapper.writeValueAsString(List.of());

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=nonexistent"))
        .andRespond(withSuccess(emptyResponse, MediaType.APPLICATION_JSON));

    assertThatThrownBy(
            () -> client.updateAcfReportField("nonexistent", 42, LOCK_HELD, NOTHING_REFUSES))
        .isInstanceOf(IllegalStateException.class);
  }

  private static Map<String, Object> pageWithStoredReportFile(Object storedReportFile) {
    return Map.of("id", 123, "acf", Map.of("investment_report_file", storedReportFile));
  }

  private void expectPageLookupAndUpdate(Map<String, Object> updateResponse) throws Exception {
    var pagesResponse =
        objectMapper.writeValueAsString(List.of(Map.of("id", 123, "slug", "test-page")));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages?slug=test-page"))
        .andRespond(withSuccess(pagesResponse, MediaType.APPLICATION_JSON));

    server
        .expect(requestTo("https://tuleva.ee/wp-json/wp/v2/pages/123"))
        .andExpect(method(POST))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andRespond(
            withSuccess(
                objectMapper.writeValueAsString(updateResponse), MediaType.APPLICATION_JSON));
  }
}
