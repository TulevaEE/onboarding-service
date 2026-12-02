package ee.tuleva.onboarding.investment.transaction;

import static java.util.Comparator.comparing;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
class TransactionAdminService {

  private static final Comparator<ReviewedBatch>
      BY_ID_SO_OVERLAPPING_SENDS_LOCK_THE_BATCHES_IN_ONE_ORDER = comparing(ReviewedBatch::id);

  private final TransactionCommandRepository commandRepository;
  private final TransactionBatchRepository batchRepository;
  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final TransactionBatchFinalizer batchFinalizer;
  private final DayFilesBuilder dayFilesBuilder;
  private final BatchConfirmations batchConfirmations;
  private final Clock clock;

  @Nullable
  private Map<String, Object> snapshotOf(TransactionCommand command) {
    return command.getBatchId() == null ? null : calculationSnapshot(command.getBatchId());
  }

  Optional<TransactionCommandResponse> getCommand(Long id) {
    return commandRepository
        .findById(id)
        .map(
            command ->
                TransactionCommandResponse.from(command, ordersOf(command), snapshotOf(command)));
  }

  Optional<TransactionBatchResponse> getBatch(Long id) {
    return batchRepository.findById(id).map(this::responseOf);
  }

  @Nullable
  private Map<String, Object> calculationSnapshot(Long batchId) {
    return TransactionAuditEvent.calculationSnapshotIn(
        auditEventRepository.findByBatchIdOrderByCreatedAt(batchId));
  }

  @Transactional
  TransactionBatchResponse giveFirstConfirmation(Long id, Long reviewedVersion, String actor) {
    TransactionBatch batch = draftBatch(id);
    batchConfirmations.giveFirst(batch, reviewedVersion, actor);
    return responseOf(batch);
  }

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
    TransactionBatch batch = draftBatch(reviewed.id());
    TwoConfirmationsRule.requireTheReviewedVersion(batch, reviewed.version(), actor.loggedAs());
    return batch;
  }

  @Transactional
  List<TransactionBatchResponse> confirmAndSend(List<ReviewedBatch> reviewedBatches, Actor actor) {
    return confirmAndFinalize(reviewedBatches, actor, batchFinalizer::finalizeConfirmedBatches);
  }

  @Transactional
  List<TransactionBatchResponse> confirmAndSend(
      List<ReviewedBatch> reviewedBatches, DayFilesFingerprint confirmedFingerprint, Actor actor) {
    return confirmAndFinalize(
        reviewedBatches,
        actor,
        (batches, sender) ->
            batchFinalizer.finalizeConfirmedBatches(batches, sender, confirmedFingerprint));
  }

  private List<TransactionBatchResponse> confirmAndFinalize(
      List<ReviewedBatch> reviewedBatches,
      Actor actor,
      BiConsumer<List<TransactionBatch>, OrderSender> finalizeTheDay) {
    SendRequestChecks.requireEachBatchOnce(reviewedBatches);
    List<ReviewedDraft> drafts =
        reviewedBatches.stream()
            .sorted(BY_ID_SO_OVERLAPPING_SENDS_LOCK_THE_BATCHES_IN_ONE_ORDER)
            .map(reviewed -> new ReviewedDraft(draftBatch(reviewed.id()), reviewed.version()))
            .toList();
    SendRequestChecks.requireOneBatchPerFund(drafts.stream().map(ReviewedDraft::batch).toList());
    OrderSender sender =
        drafts.stream()
            .map(
                draft ->
                    batchConfirmations.requireAllowedToSend(
                        draft.batch(), draft.reviewedVersion(), actor))
            .toList()
            .getFirst();
    log.info(
        "Admin confirmed transaction batches for sending: ids={}, actor={}",
        reviewedBatches.stream().map(ReviewedBatch::id).toList(),
        actor.loggedAs());
    Instant confirmedAt = Instant.now(clock);
    List<TransactionBatch> batches = drafts.stream().map(ReviewedDraft::batch).toList();
    batches.forEach(batch -> confirm(batch, actor.recordedAs(), confirmedAt));
    finalizeTheDay.accept(batches, sender);
    return batches.stream().map(this::responseOf).toList();
  }

  private record ReviewedDraft(TransactionBatch batch, Long reviewedVersion) {}

  private void confirm(TransactionBatch batch, String actor, Instant confirmedAt) {
    batch.setStatus(BatchStatus.CONFIRMED);
    batch.setConfirmedBy(actor);
    batch.setConfirmedAt(confirmedAt);
    try {
      batchRepository.saveAndFlush(batch);
    } catch (ObjectOptimisticLockingFailureException e) {
      throw new ResponseStatusException(
          CONFLICT, "Batch was modified concurrently: id=" + batch.getId());
    }
  }

  private TransactionBatch draftBatch(Long id) {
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

  private TransactionBatchResponse responseOf(TransactionBatch batch) {
    return TransactionBatchResponse.from(
        batch, orderRepository.findByBatchId(batch.getId()), calculationSnapshot(batch.getId()));
  }

  @Transactional
  TransactionBatchResponse cancelBatch(Long id, String reason, String actor) {
    TransactionBatch batch =
        batchRepository
            .findById(id)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Transaction batch not found: id=" + id));
    if (batch.getStatus() != BatchStatus.SENT) {
      throw new ResponseStatusException(
          CONFLICT,
          "Only SENT batches can be cancelled: id=" + id + ", status=" + batch.getStatus());
    }
    List<TransactionOrder> orders = orderRepository.findByBatchId(batch.getId());
    if (orders.stream().anyMatch(TransactionAdminService::isInMarket)) {
      throw new ResponseStatusException(
          CONFLICT,
          "Batch has orders past SENT and cannot be cancelled: id="
              + id
              + ", status="
              + batch.getStatus());
    }
    Instant now = Instant.now(clock);
    log.info("Admin cancelled transaction batch: id={}, actor={}, reason={}", id, actor, reason);
    batch.setStatus(BatchStatus.CANCELLED);
    batch.setCancellationReason(reason);
    batch.setCancelledBy(actor);
    batch.setCancelledAt(now);
    batchRepository.save(batch);

    orders.stream()
        .filter(order -> order.getOrderStatus() != OrderStatus.CANCELLED)
        .forEach(order -> order.setOrderStatus(OrderStatus.CANCELLED));
    orderRepository.saveAll(orders);

    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("BATCH_CANCELLED")
            .actor(actor)
            .createdAt(now)
            .payload(Map.of("reason", reason, "actor", actor, "orderCount", orders.size()))
            .build());

    return TransactionBatchResponse.from(batch, orders, calculationSnapshot(batch.getId()));
  }

  @Transactional
  TransactionBatchResponse discardBatch(Long id, String actor) {
    TransactionBatch batch = draftBatch(id);
    Instant now = Instant.now(clock);
    log.info("Admin discarded transaction batch: id={}, actor={}", id, actor);
    batch.setStatus(BatchStatus.DISCARDED);
    try {
      batchRepository.saveAndFlush(batch);
    } catch (ObjectOptimisticLockingFailureException e) {
      throw new ResponseStatusException(CONFLICT, "Batch was modified concurrently: id=" + id);
    }

    List<TransactionOrder> orders = orderRepository.findByBatchId(batch.getId());
    orders.forEach(order -> order.setOrderStatus(OrderStatus.DISCARDED));
    orderRepository.saveAll(orders);

    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("BATCH_DISCARDED")
            .actor(actor)
            .createdAt(now)
            .payload(Map.of("actor", actor, "orderCount", orders.size()))
            .build());

    return TransactionBatchResponse.from(batch, orders, calculationSnapshot(batch.getId()));
  }

  @Transactional
  TransactionOrderResponse cancelOrder(Long orderId, String reason, String actor) {
    TransactionOrder order =
        orderRepository
            .findById(orderId)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Transaction order not found: id=" + orderId));
    if (order.getOrderStatus() != OrderStatus.SENT) {
      throw new ResponseStatusException(
          CONFLICT,
          "Only SENT orders can be cancelled: id="
              + orderId
              + ", status="
              + order.getOrderStatus());
    }
    Instant now = Instant.now(clock);
    log.info(
        "Admin cancelled transaction order: id={}, actor={}, reason={}", orderId, actor, reason);
    order.setOrderStatus(OrderStatus.CANCELLED);
    orderRepository.save(order);

    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .orderId(order.getId())
            .eventType("ORDER_CANCELLED")
            .actor(actor)
            .createdAt(now)
            .payload(Map.of("reason", reason, "actor", actor))
            .build());

    return TransactionOrderResponse.from(order);
  }

  @Transactional
  TransactionOrderResponse setOrderType(Long orderId, OrderType orderType, String actor) {
    TransactionOrder order =
        orderRepository
            .findById(orderId)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Transaction order not found: id=" + orderId));
    batchConfirmations.lockForOrderTypeChange(order.getBatch());
    if (order.getOrderStatus() != OrderStatus.DRAFT) {
      throw new ResponseStatusException(
          CONFLICT,
          "Only DRAFT orders can change order type: id="
              + orderId
              + ", status="
              + order.getOrderStatus());
    }
    OrderType previousOrderType = order.getOrderType();
    Instant now = Instant.now(clock);
    log.info(
        "Admin changed transaction order type: id={}, actor={}, from={}, to={}",
        orderId,
        actor,
        previousOrderType,
        orderType);
    order.setOrderType(orderType);
    orderRepository.save(order);

    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .orderId(order.getId())
            .eventType(BatchConfirmations.ORDER_TYPE_CHANGED)
            .actor(actor)
            .createdAt(now)
            .payload(
                Map.of("from", previousOrderType.name(), "to", orderType.name(), "actor", actor))
            .build());

    return TransactionOrderResponse.from(order);
  }

  private static boolean isInMarket(TransactionOrder order) {
    return order.getOrderStatus() == OrderStatus.EXECUTED
        || order.getOrderStatus() == OrderStatus.SETTLED;
  }

  Optional<byte[]> exportFile(Long id, String type) {
    if (!TransactionBatchResponse.EXPORT_TYPES.contains(type)) {
      return Optional.empty();
    }
    return batchRepository
        .findById(id)
        .flatMap(batch -> Optional.ofNullable(batch.getMetadata().get(type)))
        .filter(String.class::isInstance)
        .map(export -> Base64.getDecoder().decode((String) export));
  }

  TransactionDailySummary dailySummary() {
    LocalDate today = LocalDate.now(clock);
    List<TransactionDailySummary.FundSummary> funds =
        Arrays.stream(TulevaFund.values()).map(fund -> fundSummary(fund, today)).toList();
    return new TransactionDailySummary(today, funds);
  }

  private TransactionDailySummary.FundSummary fundSummary(TulevaFund fund, LocalDate today) {
    List<TransactionOrder> unsettledOrders = orderRepository.findUnsettledOrders(fund, today);
    Optional<TransactionBatch> latestBatch =
        batchRepository.findFirstByFundOrderByCreatedAtDesc(fund);
    return new TransactionDailySummary.FundSummary(
        fund,
        unsettledOrders.size(),
        unsettledOrders.stream()
            .map(TransactionOrder::getOrderAmount)
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add),
        latestBatch.map(TransactionBatch::getId).orElse(null),
        latestBatch.map(TransactionBatch::getStatus).orElse(null),
        latestBatch.map(TransactionBatch::getCreatedAt).orElse(null));
  }

  private List<TransactionOrder> ordersOf(TransactionCommand command) {
    return command.getBatchId() == null
        ? List.of()
        : orderRepository.findByBatchId(command.getBatchId());
  }
}
