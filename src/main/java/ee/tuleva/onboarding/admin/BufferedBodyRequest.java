package ee.tuleva.onboarding.admin;

import static java.nio.charset.StandardCharsets.UTF_8;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;

final class BufferedBodyRequest extends HttpServletRequestWrapper {

  private final byte[] body;

  BufferedBodyRequest(HttpServletRequest request) throws IOException {
    super(request);
    this.body = request.getInputStream().readAllBytes();
  }

  byte[] body() {
    return body.clone();
  }

  @Override
  public ServletInputStream getInputStream() {
    return new BufferedInputStream(new ByteArrayInputStream(body));
  }

  @Override
  public BufferedReader getReader() {
    return new BufferedReader(new InputStreamReader(getInputStream(), characterEncoding()));
  }

  private Charset characterEncoding() {
    String encoding = getCharacterEncoding();
    return encoding == null ? UTF_8 : Charset.forName(encoding);
  }

  private static final class BufferedInputStream extends ServletInputStream {

    private final ByteArrayInputStream buffered;

    private BufferedInputStream(ByteArrayInputStream buffered) {
      this.buffered = buffered;
    }

    @Override
    public boolean isFinished() {
      return buffered.available() == 0;
    }

    @Override
    public boolean isReady() {
      return !isFinished();
    }

    @Override
    public void setReadListener(ReadListener listener) {
      try {
        if (isReady()) {
          listener.onDataAvailable();
        }
        if (isFinished()) {
          listener.onAllDataRead();
        }
      } catch (IOException e) {
        listener.onError(e);
      }
    }

    @Override
    public int read() {
      return buffered.read();
    }

    @Override
    public int read(byte[] bytes, int offset, int length) {
      return buffered.read(bytes, offset, length);
    }
  }
}
