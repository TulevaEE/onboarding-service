package ee.tuleva.onboarding.investment.transaction.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Object;

@ExtendWith(MockitoExtension.class)
class SebFundConfirmationS3SourceTest {

  private static final Instant NOW = Instant.parse("2026-02-10T10:00:00Z");

  @Mock private S3Client s3Client;

  private SebFundConfirmationS3Source source;

  @BeforeEach
  void setUp() {
    source = new SebFundConfirmationS3Source(s3Client, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void recentKeys_listsThePdfsUploadedWithinTheLookbackOldestFirstAcrossEveryPage() {
    S3Object lastHour = object("seb-confirmations/DLA0000001-001.pdf", NOW.minusSeconds(3600));
    S3Object thirteenDaysAgo =
        object("seb-confirmations/DLA0000003-002.pdf", NOW.minusSeconds(86_400 * 13L));
    given(
            s3Client.listObjectsV2(
                ListObjectsV2Request.builder()
                    .bucket("tuleva-investment-reports")
                    .prefix("seb-confirmations/")
                    .build()))
        .willReturn(
            ListObjectsV2Response.builder()
                .contents(object("seb-confirmations/", NOW), lastHour)
                .isTruncated(true)
                .nextContinuationToken("next")
                .build());
    given(
            s3Client.listObjectsV2(
                ListObjectsV2Request.builder()
                    .bucket("tuleva-investment-reports")
                    .prefix("seb-confirmations/")
                    .continuationToken("next")
                    .build()))
        .willReturn(
            ListObjectsV2Response.builder()
                .contents(
                    object("seb-confirmations/DLA0000002-001.pdf", NOW.minusSeconds(86_400 * 15L)),
                    thirteenDaysAgo)
                .isTruncated(false)
                .build());

    assertThat(source.recentKeys()).containsExactly(thirteenDaysAgo.key(), lastHour.key());
  }

  @Test
  void allKeys_listsEveryPdfWhateverItsAgeOldestFirst() {
    S3Object lastHour = object("seb-confirmations/DLA0000001-001.pdf", NOW.minusSeconds(3600));
    S3Object lastSpring =
        object("seb-confirmations/DLA0000002-001.pdf", NOW.minusSeconds(86_400 * 290L));
    given(s3Client.listObjectsV2(any(ListObjectsV2Request.class)))
        .willReturn(
            ListObjectsV2Response.builder()
                .contents(object("seb-confirmations/", NOW), lastHour, lastSpring)
                .isTruncated(false)
                .build());

    assertThat(source.allKeys()).containsExactly(lastSpring.key(), lastHour.key());
  }

  @Test
  void allKeys_listsPdfsUploadedInTheSameSecondByKeyWhateverTheirMilliseconds() {
    Instant second = NOW.minusSeconds(3600);
    S3Object first = object("seb-confirmations/DLA0000001-001.pdf", second.plusMillis(900));
    S3Object resent = object("seb-confirmations/DLA0000001-002.pdf", second.plusMillis(100));
    given(s3Client.listObjectsV2(any(ListObjectsV2Request.class)))
        .willReturn(
            ListObjectsV2Response.builder().contents(first, resent).isTruncated(false).build());

    assertThat(source.allKeys()).containsExactly(first.key(), resent.key());
  }

  @Test
  void get_returnsTheObjectBytesWithTheUploadTimeOfTheRevisionItDownloaded() {
    Instant uploadedAt = NOW.minusSeconds(60);
    given(
            s3Client.getObjectAsBytes(
                GetObjectRequest.builder()
                    .bucket("tuleva-investment-reports")
                    .key("seb-confirmations/DLA0000001-001.pdf")
                    .build()))
        .willReturn(
            ResponseBytes.fromByteArray(
                GetObjectResponse.builder().lastModified(uploadedAt).build(), new byte[] {1, 2}));

    assertThat(source.get("seb-confirmations/DLA0000001-001.pdf"))
        .hasValueSatisfying(
            downloaded -> {
              assertThat(downloaded.pdf()).containsExactly(1, 2);
              assertThat(downloaded.uploadedAt()).isEqualTo(uploadedAt);
            });
  }

  @Test
  void get_failsWhenS3DoesNotSayWhenTheRevisionItReturnedWasUploaded() {
    given(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
        .willReturn(
            ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), new byte[] {1, 2}));

    assertThatThrownBy(() -> source.get("seb-confirmations/DLA0000001-001.pdf"))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void get_isEmptyWhenTheObjectDisappeared() {
    given(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
        .willThrow(NoSuchKeyException.builder().build());

    assertThat(source.get("seb-confirmations/DLA0000001-001.pdf")).isEqualTo(Optional.empty());
  }

  @Test
  void tradeReference_isTheFileNameWithoutItsSequenceSuffix() {
    assertThat(SebFundConfirmationS3Source.tradeReference("seb-confirmations/DLA0000001-001.pdf"))
        .isEqualTo("DLA0000001");
  }

  private static S3Object object(String key, Instant lastModified) {
    return S3Object.builder().key(key).lastModified(lastModified).build();
  }
}
