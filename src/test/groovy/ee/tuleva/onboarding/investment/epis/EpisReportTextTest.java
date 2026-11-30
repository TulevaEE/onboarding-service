package ee.tuleva.onboarding.investment.epis;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import org.junit.jupiter.api.Test;

class EpisReportTextTest {

  private static final String HEADER = "Väärtpaber;Täitmise kuupäev;Ühekordsed maksed";

  @Test
  void readsAUtf8Report() {
    assertThat(EpisReportText.decode(HEADER.getBytes(UTF_8))).isEqualTo(HEADER);
  }

  @Test
  void readsAWindowsBalticReport_withItsEstonianLettersIntact() {
    byte[] windowsBaltic = HEADER.getBytes(Charset.forName("windows-1257"));

    assertThat(EpisReportText.decode(windowsBaltic)).isEqualTo(HEADER);
  }

  @Test
  void dropsAUtf8ByteOrderMark() {
    byte[] header = HEADER.getBytes(UTF_8);
    byte[] withBom = new byte[header.length + 3];
    withBom[0] = (byte) 0xEF;
    withBom[1] = (byte) 0xBB;
    withBom[2] = (byte) 0xBF;
    System.arraycopy(header, 0, withBom, 3, header.length);

    assertThat(EpisReportText.decode(withBom)).isEqualTo(HEADER);
  }

  @Test
  void readsAnEmptyReportAsEmptyText() {
    assertThat(EpisReportText.decode(new byte[0])).isEmpty();
  }

  @Test
  void readsAReportInTheCharsetItDeclares() {
    byte[] utf16 = HEADER.getBytes(Charset.forName("UTF-16"));

    assertThat(EpisReportText.decode(utf16, Charset.forName("UTF-16"))).isEqualTo(HEADER);
  }

  @Test
  void dropsAUtf8ByteOrderMarkInADeclaredUtf8Report() {
    byte[] withBom = ("\uFEFF" + HEADER).getBytes(UTF_8);

    assertThat(EpisReportText.decode(withBom, UTF_8)).isEqualTo(HEADER);
  }

  @Test
  void refusesAReportThatIsNotValidInItsDeclaredCharset() {
    byte[] windowsBaltic = HEADER.getBytes(Charset.forName("windows-1257"));

    assertThatThrownBy(() -> EpisReportText.decode(windowsBaltic, UTF_8))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
