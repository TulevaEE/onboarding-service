package ee.tuleva.onboarding.investment.transaction.ingest;

import static java.util.Objects.requireNonNull;
import static tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
class OrderEmailCopyRecordReader {

  private static final JsonMapper JSON =
      JsonMapper.builder().disable(FAIL_ON_UNKNOWN_PROPERTIES).build();

  private final Clock clock;

  OrderEmailCopy read(String gmailId, byte[] json) {
    UploadedRecord uploaded = JSON.readValue(json, UploadedRecord.class);
    if (!uploaded.gmailId().equals(gmailId)) {
      throw new IllegalArgumentException(
          "Order e-mail copy holds another e-mail: keyGmailId="
              + gmailId
              + ", recordGmailId="
              + uploaded.gmailId());
    }
    return OrderEmailCopy.builder()
        .gmailId(uploaded.gmailId())
        .sentAt(uploaded.sentAt())
        .fromAddress(uploaded.from())
        .toAddresses(uploaded.to())
        .ccAddresses(uploaded.cc())
        .subject(uploaded.subject())
        .attachments(uploaded.attachments())
        .listUnsubscribe(uploaded.listUnsubscribe())
        .unsubscribeLink(uploaded.unsubscribeLink())
        .importedAt(clock.instant())
        .build();
  }

  record UploadedRecord(
      String gmailId,
      Instant sentAt,
      String from,
      List<String> to,
      List<String> cc,
      String subject,
      List<OrderEmailCopyAttachment> attachments,
      Boolean listUnsubscribe,
      Boolean unsubscribeLink) {

    UploadedRecord {
      requireNonNull(gmailId, "gmailId");
      requireNonNull(sentAt, "sentAt");
      requireNonNull(from, "from");
      requireNonNull(to, "to");
      requireNonNull(cc, "cc");
      requireNonNull(subject, "subject");
      requireNonNull(attachments, "attachments");
      requireNonNull(listUnsubscribe, "listUnsubscribe");
      requireNonNull(unsubscribeLink, "unsubscribeLink");
    }
  }
}
