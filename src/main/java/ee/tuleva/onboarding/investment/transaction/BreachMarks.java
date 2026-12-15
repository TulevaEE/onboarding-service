package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@NullMarked
class BreachMarks {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final int WORKING_DAYS_WITHIN_WHICH_THE_REBALANCE_FOLLOWS = 2;

  private final TransactionBatchRepository batchRepository;
  private final TransactionCommandRepository commandRepository;
  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final BatchConfirmations batchConfirmations;
  private final PreTradeCheckGate preTradeCheckGate;
  private final EstonianCalendar estonianCalendar;
  private final Clock clock;

  @Transactional
  BreachMark markTechnical(Long batchId, MarkTechnicalBreachRequest request, String actor) {
    return mark(
        batchId,
        BreachMark.technical(
            request.kind(), request.isin(), request.reason(), actor, Instant.now(clock)));
  }

  @Transactional
  BreachMark markReal(Long batchId, MarkRealBreachRequest request, String actor) {
    Instant markedAt = Instant.now(clock);
    requireARebalanceWithinTwoWorkingDays(
        batchId, request.rebalanceOn(), LocalDate.ofInstant(markedAt, TALLINN));
    return mark(
        batchId,
        BreachMark.realWithRebalanceOn(
            request.rebalanceOn(), request.isin(), request.reason(), actor, markedAt));
  }

  private void requireARebalanceWithinTwoWorkingDays(
      Long batchId, LocalDate rebalanceOn, LocalDate markedOn) {
    LocalDate lastDay =
        estonianCalendar.addBusinessDays(markedOn, WORKING_DAYS_WITHIN_WHICH_THE_REBALANCE_FOLLOWS);
    if (rebalanceOn.isBefore(markedOn)
        || rebalanceOn.isAfter(lastDay)
        || !estonianCalendar.isBusinessDay(rebalanceOn)) {
      throw new TransactionBatchRefusedException(
          "The Rebalance must follow on a working day from %s to %s: batchId=%s, rebalanceOn=%s"
              .formatted(markedOn, lastDay, batchId, rebalanceOn));
    }
  }

  private BreachMark mark(Long batchId, BreachMark mark) {
    TransactionBatch batch = DraftBatches.requireDraft(batchRepository, batchId);
    if (preTradeCheckGate.recordedFor(batch).stream().noneMatch(mark::covers)) {
      throw new TransactionBatchRefusedException(
          "The calculation has no such breach to mark: batchId=%s, type=%s, kind=%s, isin=%s"
              .formatted(batchId, mark.type(), mark.kind(), mark.isin()));
    }
    if (!mark.appliesTo(orderRepository.findByBatchId(batchId))) {
      throw new TransactionBatchRefusedException(
          "The batch buys the instrument that is over its hard limit: batchId=%s, isin=%s"
              .formatted(batchId, mark.isin()));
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
    command.setBreachMarks(BreachMark.replacingTheSameBreach(command.getBreachMarks(), mark));
    commandRepository.save(command);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType(auditEventOf(mark.type()))
            .actor(mark.markedBy())
            .createdAt(mark.markedAt())
            .payload(payloadOf(mark))
            .build());
    return mark;
  }

  private static String auditEventOf(BreachMarkType type) {
    return switch (type) {
      case TECHNICAL -> "TECHNICAL_BREACH_MARKED";
      case REAL_REBALANCE_FOLLOWS -> "REAL_BREACH_MARKED";
    };
  }

  private static Map<String, Object> payloadOf(BreachMark mark) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("kind", mark.kind().name());
    if (mark.isin() != null) {
      payload.put("isin", mark.isin());
    }
    payload.put("reason", mark.reason());
    if (mark.rebalanceOn() != null) {
      payload.put("rebalanceOn", mark.rebalanceOn().toString());
    }
    return payload;
  }
}
