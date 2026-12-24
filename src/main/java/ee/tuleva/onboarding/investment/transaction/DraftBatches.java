package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import org.springframework.web.server.ResponseStatusException;

final class DraftBatches {

  private DraftBatches() {}

  static TransactionBatch requireDraft(TransactionBatchRepository batchRepository, Long id) {
    TransactionBatch batch =
        batchRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Transaction batch not found: id=" + id));
    if (batch.getStatus() != BatchStatus.DRAFT) {
      throw new ResponseStatusException(
          CONFLICT, "Batch not in DRAFT status: id=" + id + ", status=" + batch.getStatus());
    }
    return batch;
  }
}
