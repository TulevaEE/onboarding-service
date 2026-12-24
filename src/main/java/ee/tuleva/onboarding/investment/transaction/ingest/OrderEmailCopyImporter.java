package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.transaction.ingest.OrderEmailCopyS3Source.OrderEmailCopyKey;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class OrderEmailCopyImporter {

  private final OrderEmailCopyS3Source s3Source;
  private final OrderEmailCopyRecordReader reader;
  private final OrderEmailCopyRepository repository;

  int importNew() {
    Set<String> imported = repository.findAllGmailIds();
    return (int)
        s3Source.list().stream()
            .filter(key -> !imported.contains(key.gmailId()))
            .filter(this::importedWithoutStoppingTheOthers)
            .count();
  }

  private boolean importedWithoutStoppingTheOthers(OrderEmailCopyKey key) {
    try {
      repository.save(reader.read(key.gmailId(), s3Source.get(key)));
      log.info("Imported order e-mail copy: key={}", key.s3Key());
      return true;
    } catch (RuntimeException e) {
      log.error(
          "Order e-mail copy not imported, skipping: key={}, error={}",
          key.s3Key(),
          e.getMessage(),
          e);
      return false;
    }
  }
}
