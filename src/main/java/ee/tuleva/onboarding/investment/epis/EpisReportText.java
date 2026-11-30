package ee.tuleva.onboarding.investment.epis;

import static java.nio.charset.CodingErrorAction.REPORT;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.Arrays;

public final class EpisReportText {

  private static final Charset WINDOWS_BALTIC = Charset.forName("windows-1257");
  private static final byte[] UTF_8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

  private EpisReportText() {}

  public static String decode(byte[] bytes) {
    byte[] content = withoutUtf8Bom(bytes);
    try {
      return UTF_8
          .newDecoder()
          .onMalformedInput(REPORT)
          .onUnmappableCharacter(REPORT)
          .decode(ByteBuffer.wrap(content))
          .toString();
    } catch (CharacterCodingException notUtf8) {
      return new String(content, WINDOWS_BALTIC);
    }
  }

  private static byte[] withoutUtf8Bom(byte[] bytes) {
    boolean startsWithBom =
        bytes.length >= UTF_8_BOM.length
            && Arrays.equals(Arrays.copyOf(bytes, UTF_8_BOM.length), UTF_8_BOM);
    return startsWithBom ? Arrays.copyOfRange(bytes, UTF_8_BOM.length, bytes.length) : bytes;
  }
}
