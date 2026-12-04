package ee.tuleva.onboarding.investment.transaction.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

@Component
@RequiredArgsConstructor
class OrderEmailCopyS3Source {

  private static final String BUCKET = "tuleva-investment-reports";
  private static final String PREFIX = "order-email-copies/";
  private static final String SUFFIX = ".json";

  private final S3Client s3Client;

  List<OrderEmailCopyKey> list() {
    List<OrderEmailCopyKey> keys = new ArrayList<>();
    @Nullable String continuationToken = null;
    do {
      ListObjectsV2Response page = s3Client.listObjectsV2(request(continuationToken));
      page.contents().stream()
          .map(S3Object::key)
          .filter(OrderEmailCopyS3Source::isCopyRecord)
          .map(OrderEmailCopyS3Source::keyOf)
          .forEach(keys::add);
      continuationToken =
          Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
    } while (continuationToken != null);
    return keys;
  }

  byte[] get(OrderEmailCopyKey key) {
    GetObjectRequest request = GetObjectRequest.builder().bucket(BUCKET).key(key.s3Key()).build();
    try (ResponseInputStream<GetObjectResponse> response = s3Client.getObject(request)) {
      return response.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Order e-mail copy not read: bucket=" + BUCKET + ", key=" + key.s3Key(), e);
    }
  }

  private static boolean isCopyRecord(String key) {
    return key.endsWith(SUFFIX) && key.length() > PREFIX.length() + SUFFIX.length();
  }

  private static OrderEmailCopyKey keyOf(String s3Key) {
    return new OrderEmailCopyKey(
        s3Key, s3Key.substring(PREFIX.length(), s3Key.length() - SUFFIX.length()));
  }

  private static ListObjectsV2Request request(@Nullable String continuationToken) {
    ListObjectsV2Request.Builder request =
        ListObjectsV2Request.builder().bucket(BUCKET).prefix(PREFIX);
    if (continuationToken != null) {
      request.continuationToken(continuationToken);
    }
    return request.build();
  }

  record OrderEmailCopyKey(String s3Key, String gmailId) {}
}
