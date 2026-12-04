package ee.tuleva.onboarding.investment.transaction.ingest;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest
@Import({
  OrderEmailCopyImporter.class,
  OrderEmailCopyS3Source.class,
  OrderEmailCopyRecordReader.class,
  OrderEmailCopyImporterIT.FixedClock.class
})
class OrderEmailCopyImporterIT {

  private static final Instant NOW = Instant.parse("2026-12-02T11:05:00Z");
  private static final String FT_COPY_KEY = "order-email-copies/18f0c00000000001.json";
  private static final String SEB_COPY_KEY = "order-email-copies/18f0c00000000002.json";

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @MockitoBean S3Client s3Client;
  @Autowired OrderEmailCopyImporter importer;
  @Autowired JdbcClient jdbcClient;

  @Test
  void importsEachCopyOnceIntoTheTableTheDashboardReads() {
    givenObjects(
        Map.of(
            FT_COPY_KEY,
            """
            {"gmailId":"18f0c00000000001","sentAt":"2026-12-02T10:58:00.000Z",
             "from":"staff1@tuleva.ee","to":["orders@desk.example"],
             "cc":["funds@tuleva.ee","staff2@tuleva.ee"],"subject":"Tuleva ETF orders 02.12.2026 – MOC",
             "attachments":[{"name":"FT_ETF_orders_02122026.xlsx","sha256":"ab12","orderRows":2}],
             "listUnsubscribe":true,"unsubscribeLink":false}
            """,
            SEB_COPY_KEY,
            """
            {"gmailId":"18f0c00000000002","sentAt":"2026-12-02T11:01:00.000Z",
             "from":"staff1@tuleva.ee","to":["custody@bank.example","funddesk@bank.example"],"cc":[],
             "subject":"Tuleva fund orders","attachments":[
               {"name":"SEB_FUND_ORDERS_02122026.csv","sha256":"cd34","orderRows":3},
               {"name":"notes.txt","sha256":"ef56","orderRows":null}],
             "listUnsubscribe":false,"unsubscribeLink":true,"addedLater":"ignored"}
            """));

    int firstRun = importer.importNew();
    int secondRun = importer.importNew();

    assertThat(List.of(firstRun, secondRun)).containsExactly(2, 0);
    assertThat(
            jdbcClient
                .sql(
                    """
                    SELECT gmail_id, sent_at, from_address, CAST(to_addresses AS text) AS to_addresses,
                           CAST(cc_addresses AS text) AS cc_addresses, subject,
                           CAST(attachments AS text) AS attachments, list_unsubscribe,
                           unsubscribe_link, imported_at
                    FROM investment_order_email_copy ORDER BY gmail_id
                    """)
                .query(
                    (rs, rowNum) ->
                        new StoredCopy(
                            rs.getString("gmail_id"),
                            rs.getTimestamp("sent_at").toInstant(),
                            rs.getString("from_address"),
                            json(rs.getString("to_addresses")),
                            json(rs.getString("cc_addresses")),
                            rs.getString("subject"),
                            json(rs.getString("attachments")),
                            rs.getBoolean("list_unsubscribe"),
                            rs.getBoolean("unsubscribe_link"),
                            rs.getTimestamp("imported_at").toInstant()))
                .list())
        .containsExactly(
            new StoredCopy(
                "18f0c00000000001",
                Instant.parse("2026-12-02T10:58:00Z"),
                "staff1@tuleva.ee",
                json("[\"orders@desk.example\"]"),
                json("[\"funds@tuleva.ee\",\"staff2@tuleva.ee\"]"),
                "Tuleva ETF orders 02.12.2026 – MOC",
                json(
                    "[{\"name\":\"FT_ETF_orders_02122026.xlsx\",\"sha256\":\"ab12\",\"orderRows\":2}]"),
                true,
                false,
                NOW),
            new StoredCopy(
                "18f0c00000000002",
                Instant.parse("2026-12-02T11:01:00Z"),
                "staff1@tuleva.ee",
                json("[\"custody@bank.example\",\"funddesk@bank.example\"]"),
                json("[]"),
                "Tuleva fund orders",
                json(
                    "[{\"name\":\"SEB_FUND_ORDERS_02122026.csv\",\"sha256\":\"cd34\",\"orderRows\":3},"
                        + "{\"name\":\"notes.txt\",\"sha256\":\"ef56\",\"orderRows\":null}]"),
                false,
                true,
                NOW));
  }

  @Test
  void aCopyAlreadyImportedIsNotFetchedAgain() {
    givenObjects(
        Map.of(
            FT_COPY_KEY,
            """
            {"gmailId":"18f0c00000000001","sentAt":"2026-12-02T10:58:00Z","from":"staff1@tuleva.ee",
             "to":["orders@desk.example"],"cc":[],"subject":"s","attachments":[],
             "listUnsubscribe":false,"unsubscribeLink":false}
            """));
    importer.importNew();
    clearInvocations(s3Client);

    importer.importNew();

    then(s3Client).should(never()).getObject(any(GetObjectRequest.class));
  }

  @Test
  void anUnreadableCopyDoesNotKeepTheOthersOut() {
    givenObjects(
        Map.of(
            FT_COPY_KEY,
            "{\"gmailId\":\"18f0c00000000001\"}",
            SEB_COPY_KEY,
            """
            {"gmailId":"18f0c00000000002","sentAt":"2026-12-02T11:01:00Z","from":"staff1@tuleva.ee",
             "to":["custody@bank.example"],"cc":[],"subject":"s","attachments":[],
             "listUnsubscribe":false,"unsubscribeLink":false}
            """));

    int imported = importer.importNew();

    assertThat(imported).isEqualTo(1);
    assertThat(
            jdbcClient
                .sql("SELECT gmail_id FROM investment_order_email_copy")
                .query(String.class)
                .list())
        .containsExactly("18f0c00000000002");
  }

  private void givenObjects(Map<String, String> bodiesByKey) {
    given(s3Client.listObjectsV2(any(ListObjectsV2Request.class)))
        .willReturn(
            ListObjectsV2Response.builder()
                .contents(
                    bodiesByKey.keySet().stream()
                        .sorted()
                        .map(key -> S3Object.builder().key(key).build())
                        .toList())
                .isTruncated(false)
                .build());
    given(s3Client.getObject(any(GetObjectRequest.class)))
        .willAnswer(
            invocation -> {
              GetObjectRequest request = invocation.getArgument(0);
              return new ResponseInputStream<>(
                  GetObjectResponse.builder().build(),
                  AbortableInputStream.create(
                      new ByteArrayInputStream(bodiesByKey.get(request.key()).getBytes(UTF_8))));
            });
  }

  private static JsonNode json(String text) {
    return JsonMapper.builder().build().readTree(text);
  }

  record StoredCopy(
      String gmailId,
      Instant sentAt,
      String fromAddress,
      JsonNode toAddresses,
      JsonNode ccAddresses,
      String subject,
      JsonNode attachments,
      boolean listUnsubscribe,
      boolean unsubscribeLink,
      Instant importedAt) {}
}
