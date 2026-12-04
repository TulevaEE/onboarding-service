package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.SendRequestChecks.BY_ID_SO_OVERLAPPING_SENDS_LOCK_THE_BATCHES_IN_ONE_ORDER;

import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailDrafts;
import ee.tuleva.onboarding.investment.transaction.export.DraftDay;
import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@NullMarked
class DayFilesPreviewService {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);

  private final TransactionBatchRepository batchRepository;
  private final DayFilesBuilder dayFilesBuilder;
  private final CustodianOrderEmailDrafts emailDrafts;
  private final Clock clock;

  @Transactional(readOnly = true)
  DayFilesPreview previewDay(List<ReviewedBatch> reviewedBatches, Actor actor) {
    SendRequestChecks.requireEachBatchOnce(reviewedBatches);
    List<TransactionBatch> batches =
        reviewedBatches.stream()
            .sorted(BY_ID_SO_OVERLAPPING_SENDS_LOCK_THE_BATCHES_IN_ONE_ORDER)
            .map(reviewed -> reviewedDraft(reviewed, actor))
            .toList();
    SendRequestChecks.requireOneBatchPerFund(batches);
    Instant previewedAt = Instant.now(clock);
    DayFiles theDay = dayFilesBuilder.build(batches, previewedAt);
    return DayFilesPreview.of(
        theDay.brokerFiles(),
        previewedAt,
        emailDrafts.of(
            new DraftDay(
                previewedAt.atZone(TALLINN).toLocalDate(),
                FileStamp.firstPackage(previewedAt),
                theDay.orders(),
                theDay.brokerFiles())));
  }

  private TransactionBatch reviewedDraft(ReviewedBatch reviewed, Actor actor) {
    TransactionBatch batch = DraftBatches.requireDraft(batchRepository, reviewed.id());
    TwoConfirmationsRule.requireTheReviewedVersion(batch, reviewed.version(), actor.loggedAs());
    return batch;
  }
}
