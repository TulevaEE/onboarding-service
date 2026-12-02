package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.SendRequestChecks.BY_ID_SO_OVERLAPPING_SENDS_LOCK_THE_BATCHES_IN_ONE_ORDER;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@NullMarked
class DayFilesPreviewService {

  private final TransactionBatchRepository batchRepository;
  private final DayFilesBuilder dayFilesBuilder;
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
    return DayFilesPreview.of(
        dayFilesBuilder.build(batches, previewedAt).brokerFiles(), previewedAt);
  }

  private TransactionBatch reviewedDraft(ReviewedBatch reviewed, Actor actor) {
    TransactionBatch batch = DraftBatches.requireDraft(batchRepository, reviewed.id());
    TwoConfirmationsRule.requireTheReviewedVersion(batch, reviewed.version(), actor.loggedAs());
    return batch;
  }
}
