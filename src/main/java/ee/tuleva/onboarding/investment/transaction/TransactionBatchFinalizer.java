package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingBatch;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailSender;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.DayPackage;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import ee.tuleva.onboarding.investment.transaction.export.GoogleDriveProperties;
import ee.tuleva.onboarding.investment.transaction.export.OrderDay;
import ee.tuleva.onboarding.investment.transaction.export.TransactionExportService;
import ee.tuleva.onboarding.investment.transaction.export.TransactionExportUploader;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionBatchFinalizer {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final int FIRST_PACKAGE = 1;

  private final TransactionOrderRepository orderRepository;
  private final TransactionBatchRepository batchRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final DayFilesBuilder dayFilesBuilder;
  private final TransactionExportService exportService;
  private final ApplicationEventPublisher eventPublisher;
  private final GoogleDriveProperties driveProperties;
  @Nullable private final TransactionExportUploader exportUploader;
  private final CustodianOrderEmailSender custodianOrderEmailSender;
  private final OrderSends orderSends;
  private final PlatformTransactionManager transactionManager;
  private final Clock clock;

  private static void requireUnsent(TransactionBatch batch) {
    if (batch.getStatus() == BatchStatus.SENT) {
      throw new IllegalStateException(
          "Batch already finalized: id=" + batch.getId() + ", status=" + batch.getStatus());
    }
  }

  private static void requirePreparedOn(TransactionBatch batch, LocalDate tradeDate) {
    Instant createdAt = batch.getCreatedAt();
    LocalDate preparedOn = createdAt == null ? null : createdAt.atZone(TALLINN).toLocalDate();
    if (!tradeDate.equals(preparedOn)) {
      throw new TransactionBatchRefusedException(
          ("A batch is sent only on the day it was prepared, prepare it again: batchId=%s,"
                  + " preparedOn=%s, today=%s")
              .formatted(batch.getId(), preparedOn, tradeDate));
    }
  }

  @Transactional
  public void finalizeConfirmedBatches(List<TransactionBatch> batches, OrderSender sender) {
    finalizeTheDay(batches, TheDaysSend.byToken(sender, null));
  }

  @Transactional
  public void finalizeConfirmedBatches(
      List<TransactionBatch> batches,
      OrderSender sender,
      DayFilesFingerprint confirmedFingerprint) {
    finalizeTheDay(batches, TheDaysSend.byToken(sender, confirmedFingerprint));
  }

  @Transactional
  void finalizeConfirmedOnTheDashboard(List<TransactionBatch> batches, DashboardSend send) {
    finalizeTheDay(batches, TheDaysSend.fromTheDashboard(send));
  }

  private record TheDaysSend(
      OrderSender sender,
      @Nullable String confirmedFingerprint,
      int packageNumber,
      @Nullable DashboardSend dashboard) {

    static TheDaysSend byToken(
        OrderSender sender, @Nullable DayFilesFingerprint confirmedFingerprint) {
      return new TheDaysSend(
          sender,
          confirmedFingerprint == null ? null : confirmedFingerprint.value(),
          FIRST_PACKAGE,
          null);
    }

    static TheDaysSend fromTheDashboard(DashboardSend send) {
      return new TheDaysSend(
          send.sender(), send.confirmedFingerprint(), send.packageNumber(), send);
    }

    DayPackage dayPackageMadeAt(Instant now) {
      var stamp = new FileStamp(now, packageNumber);
      return dashboard == null
          ? new DayPackage(stamp, null, Map.of())
          : new DayPackage(
              stamp, dashboard.confirmations().packageVersion(), dashboard.emailTexts());
    }

    @Nullable DashboardPackage dashboardPackage() {
      return dashboard == null ? null : dashboard.dashboardPackage();
    }

    Map<String, Object> finalizedPayload(long orderSendId) {
      Map<String, Object> payload = new HashMap<>();
      payload.put("orderSendId", orderSendId);
      payload.put("packageNumber", packageNumber);
      payload.put("sentBy", sender.email());
      if (dashboard != null) {
        payload.put("dashboard", dashboard.evidence());
      }
      return payload;
    }
  }

  private static void requireConfirmed(
      Map<ExportFile, byte[]> theDaysFiles, @Nullable String confirmedFingerprint) {
    if (confirmedFingerprint == null) {
      return;
    }
    DayFilesFingerprint atSend = DayFilesFingerprint.of(theDaysFiles);
    if (!atSend.value().equals(confirmedFingerprint)) {
      throw new TransactionBatchRefusedException(
          ("The day's files changed since they were previewed, nothing sent, preview them again:"
                  + " confirmedFingerprint=%s, fingerprintAtSend=%s")
              .formatted(confirmedFingerprint, atSend.value()));
    }
  }

  private void finalizeTheDay(List<TransactionBatch> batches, TheDaysSend send) {
    batches.forEach(TransactionBatchFinalizer::requireUnsent);
    Instant now = Instant.now(clock);
    LocalDate tradeDate = now.atZone(TALLINN).toLocalDate();
    batches.forEach(batch -> requirePreparedOn(batch, tradeDate));
    List<Long> batchIds = batches.stream().map(TransactionBatch::getId).toList();
    log.info("Finalizing batches: ids={}", batchIds);

    DayFiles theDay = dayFilesBuilder.build(batches, now);
    requireConfirmed(theDay.brokerFiles(), send.confirmedFingerprint());
    DayPackage dayPackage = send.dayPackageMadeAt(now);
    long orderSendId = recordTheSend(send, tradeDate, dayPackage, batchIds, now);
    theDay.batches().forEach(sending -> markOrdersSent(sending, now));
    List<TransactionOrder> theDaysOrders = theDay.orders();
    Map<ExportFile, byte[]> brokerFiles = theDay.brokerFiles();
    Map<String, Object> sendPayload = send.finalizedPayload(orderSendId);
    theDay
        .batches()
        .forEach(
            sending ->
                markSentWithTheDaysFiles(
                    sending.batch(),
                    sending.orders(),
                    brokerFiles,
                    batchIds,
                    now,
                    tradeDate,
                    sendPayload));
    var sendTheOrders =
        custodianOrderEmailSender.prepareSend(
            orderSendId,
            new OrderDay(
                batchIds, tradeDate, dayPackage, send.sender(), theDaysOrders, brokerFiles));

    int orderCount = theDaysOrders.size();
    runAfterCommit(
        () ->
            emailTheOrdersThenPublishToDrive(
                batchIds, dayPackage.stamp(), tradeDate, orderCount, brokerFiles, sendTheOrders));

    log.info(
        "Batches finalized: ids={}, orderCount={}, orderSendId={}, packageNumber={}",
        batchIds,
        orderCount,
        orderSendId,
        dayPackage.number());
  }

  private long recordTheSend(
      TheDaysSend send,
      LocalDate tradeDate,
      DayPackage dayPackage,
      List<Long> batchIds,
      Instant now) {
    try {
      return orderSends.record(
          new OrderSend(
              tradeDate,
              dayPackage.stamp().madeAt(),
              dayPackage.number(),
              send.confirmedFingerprint(),
              send.sender(),
              batchIds,
              send.dashboardPackage(),
              now));
    } catch (DataIntegrityViolationException e) {
      throw new TransactionBatchRefusedException(
          "This version of the dashboard's package was already sent: batchIds=" + batchIds);
    }
  }

  private void markOrdersSent(SendingBatch sending, Instant now) {
    orderRepository.saveAll(sending.markOrdersSentAt(now));
  }

  private void markSentWithTheDaysFiles(
      TransactionBatch batch,
      List<TransactionOrder> orders,
      Map<ExportFile, byte[]> brokerFiles,
      List<Long> sentTogetherWith,
      Instant now,
      LocalDate tradeDate,
      Map<String, Object> sendPayload) {
    Map<String, Object> updatedMetadata = new HashMap<>(batch.getMetadata());
    updatedMetadata.put(
        ExportFile.GENERIC_ORDERS.metadataKey(),
        encodeExport(exportService.generateOrdersExport(orders)));
    brokerFiles.forEach(
        (file, content) -> updatedMetadata.put(file.metadataKey(), encodeExport(content)));
    batch.setMetadata(updatedMetadata);

    batch.setStatus(BatchStatus.SENT);
    batchRepository.save(batch);

    Map<String, Object> payload = new HashMap<>(sendPayload);
    payload.put("tradeDate", tradeDate.toString());
    payload.put("orderCount", orders.size());
    payload.put("sentTogetherWith", sentTogetherWith);
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("BATCH_FINALIZED")
            .actor(finalizingActor(batch))
            .createdAt(now)
            .payload(payload)
            .build());
  }

  private void emailTheOrdersThenPublishToDrive(
      List<Long> batchIds,
      FileStamp stamp,
      LocalDate tradeDate,
      int orderCount,
      Map<ExportFile, byte[]> brokerFiles,
      Runnable sendTheOrders) {
    try {
      sendTheOrders.run();
    } catch (RuntimeException e) {
      log.error(
          "Order email step failed, still copying the files to Drive and publishing the batches:"
              + " batchIds={}",
          batchIds,
          e);
    }
    Map<String, String> driveFileUrls = uploadToDrive(batchIds, tradeDate, stamp, brokerFiles);
    if (!driveFileUrls.isEmpty()) {
      batchIds.forEach(batchId -> persistDriveFileUrls(batchId, driveFileUrls));
    }
    eventPublisher.publishEvent(
        new BatchFinalizedEvent(batchIds, orderCount, tradeDate.toString(), driveFileUrls));
  }

  private void persistDriveFileUrls(Long batchId, Map<String, String> driveFileUrls) {
    try {
      transactionOfItsOwn()
          .executeWithoutResult(status -> storeDriveFileUrls(batchId, driveFileUrls));
    } catch (RuntimeException e) {
      log.error("Drive file links not stored on batch: batchId={}", batchId, e);
    }
  }

  private void storeDriveFileUrls(Long batchId, Map<String, String> driveFileUrls) {
    TransactionBatch committedBatch =
        batchRepository
            .findById(batchId)
            .orElseThrow(
                () -> new IllegalStateException("Finalized batch not found: batchId=" + batchId));
    Map<String, Object> updatedMetadata = new HashMap<>(committedBatch.getMetadata());
    updatedMetadata.put("driveFileUrls", driveFileUrls);
    committedBatch.setMetadata(updatedMetadata);
    batchRepository.save(committedBatch);
  }

  private TransactionTemplate transactionOfItsOwn() {
    var transactionOfItsOwn = new TransactionTemplate(transactionManager);
    transactionOfItsOwn.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);
    return transactionOfItsOwn;
  }

  private void runAfterCommit(Runnable action) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              action.run();
            }
          });
    } else {
      action.run();
    }
  }

  private static String finalizingActor(TransactionBatch batch) {
    return batch.getConfirmedBy() == null ? "system" : batch.getConfirmedBy();
  }

  private Map<String, String> uploadToDrive(
      List<Long> batchIds, LocalDate tradeDate, FileStamp stamp, Map<ExportFile, byte[]> files) {
    if (!driveProperties.enabled() || exportUploader == null) {
      return Map.of();
    }
    try {
      return exportUploader.uploadExports(driveProperties.rootFolderId(), tradeDate, stamp, files);
    } catch (Exception e) {
      log.error("Google Drive upload failed: batchIds={}", batchIds, e);
      return Map.of();
    }
  }

  private String encodeExport(byte[] export) {
    return Base64.getEncoder().encodeToString(export);
  }
}
