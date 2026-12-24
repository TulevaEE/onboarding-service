package ee.tuleva.onboarding.admin;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.FileCopyUtils;

class BufferedBodyRequestTest {

  private static final String BODY = "{\"reason\":\"tühistatud\"}";

  @Test
  void theBufferedBodyIsWhatTheHandlerReads() throws IOException {
    var request = bufferedBody(BODY.getBytes(UTF_8));

    assertThat(request.getInputStream().readAllBytes()).isEqualTo(BODY.getBytes(UTF_8));
  }

  @Test
  void aReaderDecodesTheBodyInTheRequestsOwnEncoding() throws IOException {
    var original = requestWithBody(BODY.getBytes(ISO_8859_1));
    original.setCharacterEncoding(ISO_8859_1.name());
    var request = new BufferedBodyRequest(original, BODY.getBytes(ISO_8859_1));

    assertThat(FileCopyUtils.copyToString(request.getReader())).isEqualTo(BODY);
  }

  @Test
  void aReadListenerIsToldTheBodyIsAvailableAndThenThatAllOfItWasRead() throws IOException {
    var stream = bufferedBody(BODY.getBytes(UTF_8)).getInputStream();
    var listener = new RecordingListener(stream);

    stream.setReadListener(listener);

    assertThat(listener.events).containsExactly("data available", "all data read");
    assertThat(listener.read).isEqualTo(BODY.getBytes(UTF_8));
  }

  @Test
  void aReadListenerFailingToReadIsToldOfItsError() throws IOException {
    var stream = bufferedBody(BODY.getBytes(UTF_8)).getInputStream();
    var listener = new FailingListener();

    stream.setReadListener(listener);

    assertThat(listener.events).containsExactly("error");
  }

  private static BufferedBodyRequest bufferedBody(byte[] body) {
    return new BufferedBodyRequest(requestWithBody(new byte[0]), body);
  }

  private static MockHttpServletRequest requestWithBody(byte[] body) {
    var request = new MockHttpServletRequest("POST", "/admin/transaction-batches/send");
    request.setContent(body);
    return request;
  }

  private static final class RecordingListener implements ReadListener {

    private final ServletInputStream stream;
    private final List<String> events = new ArrayList<>();
    private byte[] read = new byte[0];

    private RecordingListener(ServletInputStream stream) {
      this.stream = stream;
    }

    @Override
    public void onDataAvailable() throws IOException {
      events.add("data available");
      read = stream.readAllBytes();
    }

    @Override
    public void onAllDataRead() {
      events.add("all data read");
    }

    @Override
    public void onError(Throwable error) {
      events.add("error");
    }
  }

  private static final class FailingListener implements ReadListener {

    private final List<String> events = new ArrayList<>();

    @Override
    public void onDataAvailable() throws IOException {
      throw new IOException("listener could not read");
    }

    @Override
    public void onAllDataRead() {
      events.add("all data read");
    }

    @Override
    public void onError(Throwable error) {
      events.add("error");
    }
  }
}
