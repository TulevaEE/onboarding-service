package ee.tuleva.onboarding.investment.transaction.ingest;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
class SebFundConfirmationRecorder {

  private final SebFundConfirmationRepository repository;
  private final SebFundConfirmationAuditRecorder auditRecorder;
  private final Clock clock;

  @Transactional
  void record(SebFundConfirmationUpload upload) {
    RecordedSebFundConfirmation uploaded = RecordedSebFundConfirmation.of(upload);
    if (repository.insertUnlessRecorded(uploaded, clock.instant())) {
      return;
    }
    RecordedSebFundConfirmation recorded =
        repository.lockByTradeReference(uploaded.tradeReference()).orElseThrow();
    if (uploaded.isALaterUploadOf(recorded) || uploaded.readsTheSameUploadDifferently(recorded)) {
      replace(recorded, uploaded);
    } else if (!uploaded.sourceFileKey().equals(recorded.sourceFileKey())) {
      log.info(
          "SEB fund confirmation left as recorded from a later upload: tradeReference={},"
              + " recordedKey={}, earlierKey={}",
          uploaded.tradeReference(),
          recorded.sourceFileKey(),
          uploaded.sourceFileKey());
    }
  }

  private void replace(RecordedSebFundConfirmation recorded, RecordedSebFundConfirmation latest) {
    repository.update(latest, clock.instant());
    if (!latest.saysTheSameAs(recorded)) {
      auditRecorder.recordReplaced(recorded, latest);
    }
  }
}
