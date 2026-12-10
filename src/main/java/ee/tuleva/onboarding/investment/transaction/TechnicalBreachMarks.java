package ee.tuleva.onboarding.investment.transaction;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@NullMarked
class TechnicalBreachMarks {

  static final String TECHNICAL_BREACH_MARKED = "TECHNICAL_BREACH_MARKED";

  private final TransactionBatchRepository batchRepository;
  private final TransactionCommandRepository commandRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final BatchConfirmations batchConfirmations;
  private final PreTradeCheckGate preTradeCheckGate;
  private final Clock clock;

  @Transactional
  TechnicalBreach mark(Long batchId, MarkTechnicalBreachRequest request, String actor) {
    TransactionBatch batch = DraftBatches.requireDraft(batchRepository, batchId);
    TechnicalBreach mark =
        new TechnicalBreach(
            request.kind(), request.isin(), request.reason(), actor, Instant.now(clock));
    if (preTradeCheckGate.recordedFor(batch).stream().noneMatch(mark::covers)) {
      throw new TransactionBatchRefusedException(
          "The calculation has no such hard-limit or reserve_hard breach to mark as technical:"
              + " batchId=%s, kind=%s, isin=%s".formatted(batchId, mark.kind(), mark.isin()));
    }
    TransactionCommand command =
        commandRepository
            .findByBatchId(batchId)
            .orElseThrow(
                () ->
                    new TransactionBatchRefusedException(
                        "The batch was not calculated by a command, there is nothing to mark:"
                            + " batchId="
                            + batchId));
    batchConfirmations.lockForDraftChange(batch);
    command.setTechnicalBreaches(
        TechnicalBreach.replacingTheSameBreach(command.getTechnicalBreaches(), mark));
    commandRepository.save(command);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType(TECHNICAL_BREACH_MARKED)
            .actor(actor)
            .createdAt(mark.markedAt())
            .payload(payloadOf(mark))
            .build());
    return mark;
  }

  private static Map<String, Object> payloadOf(TechnicalBreach mark) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("kind", mark.kind().name());
    if (mark.isin() != null) {
      payload.put("isin", mark.isin());
    }
    payload.put("reason", mark.reason());
    return payload;
  }
}
