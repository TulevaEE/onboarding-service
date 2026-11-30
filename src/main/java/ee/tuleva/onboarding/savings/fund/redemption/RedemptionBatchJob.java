package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.BankAccountType.WITHDRAWAL_EUR;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYOUT_BLOCKED;
import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentType.REDEMPTION_TRANSFER;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.payment.BatchId;
import ee.tuleva.onboarding.banking.payment.EndToEndIdConverter;
import ee.tuleva.onboarding.banking.payment.PaymentRequest;
import ee.tuleva.onboarding.banking.payment.RequestPaymentEvent;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.FundNavProvider;
import ee.tuleva.onboarding.savings.fund.LedgerRefs;
import ee.tuleva.onboarding.savings.fund.notification.RedemptionBatchCompletedEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Slf4j
@RequiredArgsConstructor
@Profile("!staging")
public class RedemptionBatchJob {
  private static final ZoneId CUTOFF_TIMEZONE = RedemptionCutoff.TALLINN;

  private final Clock clock;
  private final PublicHolidays publicHolidays;
  private final RedemptionRequestRepository redemptionRequestRepository;
  private final RedemptionStatusService redemptionStatusService;
  private final SavingsFundLedger savingsFundLedger;
  private final ApplicationEventPublisher eventPublisher;
  private final BankAccounts bankAccounts;
  private final TransactionTemplate transactionTemplate;
  private final FundNavProvider navProvider;
  private final EndToEndIdConverter endToEndIdConverter;
  private final RedemptionPayoutValidator payoutValidator;
  private final PaymentCheckService paymentCheckService;
  private final RedemptionPayoutService payoutService;
  private final RedemptionHoldNotifier holdNotifier;

  @Scheduled(fixedRateString = "1m")
  @SchedulerLock(name = "RedemptionBatchJob", lockAtMostFor = "30m", lockAtLeastFor = "10s")
  public void runJob() {
    Instant cutoff = getCutoffForProcessing();
    List<RedemptionRequest> toProcess =
        redemptionRequestRepository.findAcceptedBefore(VERIFIED, cutoff);

    if (toProcess.isEmpty()) {
      return;
    }

    LocalDate dealingDate = dealingDate(cutoff);
    var heldDealingDay =
        navProvider.findDealingDayWaitingForTheRelease(
            TKF100, dealingDate, acceptedTimes(toProcess));
    if (heldDealingDay.isPresent()) {
      log.info(
          "Redemptions wait for a dealing day's NAV, held for review until it is released: navDate={}, heldNavDate={}, requests={}",
          dealingDate,
          heldDealingDay.get(),
          toProcess.size());
      return;
    }
    log.info(
        "Running redemption job for {} verified requests submitted before {}",
        toProcess.size(),
        cutoff);
    processVerifiedRequests(toProcess, dealingDate);
  }

  private static List<Instant> acceptedTimes(List<RedemptionRequest> requests) {
    return requests.stream().map(RedemptionBatchJob::acceptedAt).filter(Objects::nonNull).toList();
  }

  private static @Nullable Instant acceptedAt(RedemptionRequest request) {
    Instant requeuedAt = request.getRequeuedAt();
    return requeuedAt != null ? requeuedAt : request.getRequestedAt();
  }

  private Instant getCutoffForProcessing() {
    var today = todayInTallinn();
    var todaysCutoff = getCutoff(today);
    var currentTime = clock.instant();
    var isTodayWorkingDay = publicHolidays.isWorkingDay(today);

    if (currentTime.isBefore(todaysCutoff) || !isTodayWorkingDay) {
      return getSecondToLastWorkingDayCutoff();
    }
    return getLastWorkingDayCutoff();
  }

  private Instant getSecondToLastWorkingDayCutoff() {
    var lastWorkingDay = publicHolidays.previousWorkingDay(todayInTallinn());
    var secondToLastWorkingDay = publicHolidays.previousWorkingDay(lastWorkingDay);
    return getCutoff(secondToLastWorkingDay);
  }

  private Instant getLastWorkingDayCutoff() {
    var lastWorkingDay = publicHolidays.previousWorkingDay(todayInTallinn());
    return getCutoff(lastWorkingDay);
  }

  private LocalDate todayInTallinn() {
    return clock.instant().atZone(CUTOFF_TIMEZONE).toLocalDate();
  }

  private LocalDate dealingDate(Instant cutoff) {
    return cutoff.atZone(CUTOFF_TIMEZONE).toLocalDate();
  }

  private Instant getCutoff(LocalDate date) {
    return RedemptionCutoff.cutoffInstant(date);
  }

  private void processVerifiedRequests(List<RedemptionRequest> toProcess, LocalDate dealingDate) {
    BigDecimal nav = getNAV(dealingDate);

    List<RedemptionRequest> payable = new ArrayList<>();
    for (RedemptionRequest request : toProcess) {
      var blockingReason = payoutValidator.findBlockingReason(request);
      if (blockingReason.isPresent()) {
        log.error(
            "Redemption cannot be paid, failing it before pricing: id={}, reason={}",
            request.getId(),
            blockingReason.get());
        stopPayment(request.getId(), blockingReason.get());
        payoutService.markAsFailed(
            request.getId(), new IllegalStateException(blockingReason.get()));
        continue;
      }
      payable.add(request);
    }

    if (payable.isEmpty()) {
      return;
    }

    BigDecimal totalCashAmount = ZERO;
    List<RedemptionRequest> priced = new ArrayList<>();
    for (RedemptionRequest request : payable) {
      try {
        BigDecimal cashAmount = priceRedemption(request, nav, dealingDate);
        if (cashAmount.compareTo(ZERO) > 0) {
          totalCashAmount = totalCashAmount.add(cashAmount);
          priced.add(request);
        }
      } catch (Exception e) {
        log.error("Failed to price redemption request: id={}", request.getId(), e);
        stopPayment(request.getId(), "Pricing failed, so nothing was paid");
        payoutService.markAsFailed(request.getId(), e);
      }
    }

    if (totalCashAmount.compareTo(ZERO) <= 0) {
      return;
    }

    List<UUID> pricedIds = priced.stream().map(RedemptionRequest::getId).toList();
    UUID batchId = BatchId.of("redemption", pricedIds);
    redemptionRequestRepository.assignBatch(pricedIds, batchId);
    transferFromFundAccount(totalCashAmount, batchId);
    PayoutResult result = processIndividualPayouts(priced, batchId);
    eventPublisher.publishEvent(
        new RedemptionBatchCompletedEvent(
            priced.size(), result.payoutCount(), result.heldCount(), totalCashAmount, nav));
  }

  private BigDecimal priceRedemption(
      RedemptionRequest request, BigDecimal nav, LocalDate dealingDate) {
    return transactionTemplate.execute(
        _ -> {
          RedemptionRequest toUpdate =
              redemptionRequestRepository.findByIdForUpdate(request.getId()).orElseThrow();

          if (toUpdate.getCashAmount() != null) {
            log.info(
                "Skipping pricing for already priced redemption: id={}, cashAmount={}",
                request.getId(),
                toUpdate.getCashAmount());
            return toUpdate.getCashAmount();
          }

          if (savingsFundLedger.hasPricingEntry(request.getId())) {
            log.warn("Ledger entry already exists for redemption pricing: id={}", request.getId());
            return ZERO;
          }

          PartyId party = toUpdate.getPartyId();
          BigDecimal amount = request.getFundUnits().multiply(nav).setScale(2, HALF_UP);

          toUpdate.setCashAmount(amount);
          toUpdate.setNavPerUnit(nav);
          redemptionRequestRepository.save(toUpdate);

          if (!toUpdate.amountReconciles()) {
            throw new IllegalStateException(
                "Priced amount does not reconcile against units times NAV: id=%s, expected=%s, actual=%s"
                    .formatted(request.getId(), toUpdate.expectedAmount(), amount));
          }

          savingsFundLedger.redeemFundUnitsFromReserved(
              LedgerRefs.from(party),
              request.getFundUnits(),
              amount,
              nav,
              dealingDate,
              request.getId());

          log.info(
              "Priced redemption request: id={}, fundUnits={}, cashAmount={}, nav={}",
              request.getId(),
              request.getFundUnits(),
              amount,
              nav);
          return amount;
        });
  }

  private void transferFromFundAccount(BigDecimal totalAmount, UUID batchId) {
    log.info("Transferring {} EUR from fund account to payout account", totalAmount);

    PaymentRequest paymentRequest =
        PaymentRequest.tulevaPaymentBuilder(endToEndIdConverter.toEndToEndId(batchId))
            .remitterIban(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR))
            .beneficiaryName("Tuleva Täiendav Kogumisfond")
            .beneficiaryIban(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR))
            .amount(totalAmount)
            .description("Redemptions batch")
            .build();

    eventPublisher.publishEvent(
        new RequestPaymentEvent(paymentRequest, batchId, REDEMPTION_TRANSFER, batchId));
    log.info("Sent batch transfer request: batchId={}, amount={}", batchId, totalAmount);
  }

  private PayoutResult processIndividualPayouts(List<RedemptionRequest> requests, UUID batchId) {
    int payoutCount = 0;
    int heldCount = 0;
    for (RedemptionRequest request : requests) {
      switch (payoutService.payOut(request.getId(), batchId)) {
        case PAID -> payoutCount++;
        case HELD -> {
          heldCount++;
          holdNotifier.notifyPayoutHeldAtPricing(withPriceWrittenByPricing(request));
        }
        case SKIPPED, FAILED_TO_SEND -> {}
      }
    }
    return new PayoutResult(payoutCount, heldCount);
  }

  private RedemptionRequest withPriceWrittenByPricing(RedemptionRequest selected) {
    return redemptionRequestRepository.findById(selected.getId()).orElseThrow();
  }

  public void retryFailedPayout(UUID requestId) {
    requireNonNull(transactionTemplate.execute(tx -> retryOrClaimReleasedPayout(requestId)))
        .ifPresent(
            claimed -> {
              payoutService.sendReleasedPayout(claimed);
              log.info("Retried released payout: id={}", claimed.getId());
            });
  }

  private Optional<RedemptionRequest> retryOrClaimReleasedPayout(UUID requestId) {
    RedemptionRequest request =
        redemptionRequestRepository
            .findByIdForUpdate(requestId)
            .orElseThrow(
                () -> new NoSuchElementException("Redemption request not found: id=" + requestId));

    if (request.getStatus() == PAYOUT_HELD) {
      return Optional.of(payoutService.claimHeldPayout(request));
    }
    retryFailed(request);
    return Optional.empty();
  }

  private void retryFailed(RedemptionRequest request) {
    UUID requestId = request.getId();
    if (request.getStatus() != FAILED) {
      throw new IllegalStateException(
          "Cannot retry payout: id=" + requestId + ", status=" + request.getStatus());
    }
    if (request.getCashAmount() == null) {
      throw new IllegalStateException("Cannot retry payout, not priced: id=" + requestId);
    }
    if (request.hasActiveHold()) {
      throw new IllegalStateException(
          "Cannot retry payout, redemption is on AML hold, release it first: id=" + requestId);
    }

    request.setErrorReason(null);
    redemptionRequestRepository.save(request);
    payoutService.payOutOnRetry(request);

    log.info("Retried failed payout: id={}, amount={}", request.getId(), request.getCashAmount());
  }

  private void stopPayment(UUID requestId, String reason) {
    paymentCheckService.recordStoppedPayment(PAYOUT_BLOCKED, requestId.toString(), reason);
  }

  private BigDecimal getNAV(LocalDate dealingDate) {
    return navProvider.getVerifiedNavForIssuingAndRedeeming(TKF100, dealingDate);
  }

  private record PayoutResult(int payoutCount, int heldCount) {}
}
