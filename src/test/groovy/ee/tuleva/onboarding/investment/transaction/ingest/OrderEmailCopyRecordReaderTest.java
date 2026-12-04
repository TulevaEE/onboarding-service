package ee.tuleva.onboarding.investment.transaction.ingest;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderEmailCopyRecordReaderTest {

  private static final Instant NOW = Instant.parse("2026-12-02T11:05:00Z");
  private final OrderEmailCopyRecordReader reader =
      new OrderEmailCopyRecordReader(Clock.fixed(NOW, ZoneOffset.UTC));

  private static final String RECORD =
      """
      {"gmailId":"18f0c00000000001","sentAt":"2026-12-02T10:58:00.000Z","from":"staff1@tuleva.ee",
       "to":["orders@desk.example"],"cc":["funds@tuleva.ee"],"subject":"Tuleva ETF orders",
       "attachments":[{"name":"FT_ETF_orders_02122026.xlsx","sha256":"ab12","orderRows":null}],
       "listUnsubscribe":false,"unsubscribeLink":true}
      """;

  @Test
  void readsTheUploadedRecordStampedWithTheImportTime() {
    OrderEmailCopy copy = reader.read("18f0c00000000001", RECORD.getBytes(UTF_8));

    assertThat(copy)
        .usingRecursiveComparison()
        .isEqualTo(
            OrderEmailCopy.builder()
                .gmailId("18f0c00000000001")
                .sentAt(Instant.parse("2026-12-02T10:58:00Z"))
                .fromAddress("staff1@tuleva.ee")
                .toAddresses(List.of("orders@desk.example"))
                .ccAddresses(List.of("funds@tuleva.ee"))
                .subject("Tuleva ETF orders")
                .attachments(
                    List.of(
                        new OrderEmailCopyAttachment("FT_ETF_orders_02122026.xlsx", "ab12", null)))
                .listUnsubscribe(false)
                .unsubscribeLink(true)
                .importedAt(NOW)
                .build());
  }

  @Test
  void refusesARecordFiledUnderAnotherEmailsKey() {
    assertThatThrownBy(() -> reader.read("18f0c00000000009", RECORD.getBytes(UTF_8)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesARecordWithoutTheUnsubscribeEvidenceRatherThanReadingItAsAbsent() {
    String withoutEvidence = RECORD.replace(",\"unsubscribeLink\":true", "");

    assertThatThrownBy(() -> reader.read("18f0c00000000001", withoutEvidence.getBytes(UTF_8)))
        .isInstanceOf(RuntimeException.class);
  }
}
