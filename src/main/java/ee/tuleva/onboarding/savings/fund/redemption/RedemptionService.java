package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.currency.Currency.EUR;
import static ee.tuleva.onboarding.event.TrackableEventType.SAVINGS_FUND_REDEMPTION_REQUESTED;
import static ee.tuleva.onboarding.ledger.UserAccount.FUND_UNITS;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.company.BoardMembershipService;
import ee.tuleva.onboarding.currency.Currency;
import ee.tuleva.onboarding.event.TrackableEvent;
import ee.tuleva.onboarding.event.TrackableEventType;
import ee.tuleva.onboarding.iban.IbanValidator;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.ledger.UnitBalanceViolationException;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.FundNavProvider;
import ee.tuleva.onboarding.savings.SavingFundDeadlinesService;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import ee.tuleva.onboarding.savings.fund.IbanWhitelistService;
import ee.tuleva.onboarding.savings.fund.LedgerRefs;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.notification.RedemptionRequestedEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
@RequiredArgsConstructor
public class RedemptionService {

  private static final int FUND_UNITS_SCALE = 5;
  private static final BigDecimal MAX_WITHDRAWAL_TOLERANCE = new BigDecimal("0.01");
  private static final Set<RedemptionRequest.Status> CANCELLABLE_STATUSES =
      Set.of(RESERVED, VERIFIED);

  private final RedemptionRequestRepository redemptionRequestRepository;
  private final RedemptionStatusService redemptionStatusService;
  private final LedgerService ledgerService;
  private final SavingsFundLedger savingsFundLedger;
  private final SavingsFundOnboardingService savingsFundOnboardingService;
  private final BoardMembershipService boardMembershipService;
  private final FundNavProvider navProvider;
  private final SavingFundPaymentRepository savingFundPaymentRepository;
  private final IbanWhitelistService ibanWhitelistService;
  private final SavingFundDeadlinesService deadlinesService;
  private final Clock clock;
  private final ApplicationEventPublisher applicationEventPublisher;
  private final ClientConnection clientConnection;

  @Transactional
  public RedemptionRequest createRedemptionRequest(
      AuthenticatedPerson authenticatedPerson,
      BigDecimal amount,
      Currency currency,
      String customerIban) {
    if (currency != EUR) {
      throw new IllegalArgumentException("Only EUR currency is supported: currency=" + currency);
    }

    validateAmountPrecision(amount);

    String canonicalIban = IbanValidator.canonicalize(customerIban);
    PartyId partyId = PartyId.from(authenticatedPerson);
    validateOnboarding(authenticatedPerson);
    validateIbanBelongsToParty(canonicalIban, partyId);

    BigDecimal nav = navProvider.getDisplayNav(TKF100);
    BigDecimal availableUnits = getEffectiveAvailableFundUnits(partyId);
    BigDecimal fundUnits = convertAmountToFundUnits(amount, nav, availableUnits);

    validateFundUnits(fundUnits, availableUnits);

    RedemptionRequest request =
        RedemptionRequest.builder()
            .userId(authenticatedPerson.getUserIdOrThrow())
            .partyType(partyId.type())
            .partyCode(partyId.code())
            .fundUnits(fundUnits)
            .requestedAmount(amount)
            .customerIban(canonicalIban)
            .status(RESERVED)
            .build();

    RedemptionRequest saved = redemptionRequestRepository.save(request);

    reserveFundUnits(partyId, fundUnits, saved.getId());
    log.info(
        "Created redemption request: id={}, userId={}, party={}, requestedAmount={}, fundUnits={}, nav={}, customerIban={}",
        saved.getId(),
        authenticatedPerson.getUserId(),
        partyId,
        amount,
        fundUnits,
        nav,
        canonicalIban);

    applicationEventPublisher.publishEvent(
        new RedemptionRequestedEvent(
            saved.getId(),
            authenticatedPerson.getUserIdOrThrow(),
            partyId,
            amount,
            fundUnits,
            canonicalIban,
            saved.getRequestedAt(),
            deadlinesService.getCancellationDeadline(saved),
            deadlinesService.getFulfillmentDeadline(saved)));
    applicationEventPublisher.publishEvent(
        new TrackableEvent(
            authenticatedPerson,
            SAVINGS_FUND_REDEMPTION_REQUESTED,
            Map.of("redemptionRequestId", saved.getId(), "amount", amount),
            clientConnection.origin()));

    if (!authenticatedPerson.isActingAsSelf() && partyId.type() == PartyId.Type.PERSON) {
      applicationEventPublisher.publishEvent(
          new TrackableEvent(
              authenticatedPerson,
              TrackableEventType.MINOR_REDEMPTION,
              Map.of(
                  "childPersonalCode", partyId.code(),
                  "redemptionRequestId", saved.getId(),
                  "amount", amount)));
    }

    return saved;
  }

  private void reserveFundUnits(PartyId partyId, BigDecimal fundUnits, UUID redemptionRequestId) {
    try {
      savingsFundLedger.reserveFundUnitsForRedemption(
          LedgerRefs.from(partyId), fundUnits, redemptionRequestId);
    } catch (UnitBalanceViolationException concurrentRequestTookTheUnits) {
      throw new InsufficientFundUnitsException(fundUnits, concurrentRequestTookTheUnits);
    }
  }

  private BigDecimal convertAmountToFundUnits(
      BigDecimal amount, BigDecimal nav, BigDecimal availableUnits) {
    BigDecimal fundUnits = amount.divide(nav, FUND_UNITS_SCALE, HALF_UP);
    BigDecimal maxWithdrawalValue = availableUnits.multiply(nav);
    BigDecimal difference = amount.subtract(maxWithdrawalValue).abs();

    if (availableUnits.signum() > 0 && difference.compareTo(MAX_WITHDRAWAL_TOLERANCE) <= 0) {
      log.info(
          "Max withdrawal detected: requestedAmount={}, maxValue={}, roundingToAllUnits={}",
          amount,
          maxWithdrawalValue,
          availableUnits);
      return availableUnits;
    }

    return fundUnits;
  }

  public List<RedemptionRequest> getPendingRedemptionsForParty(PartyId partyId) {
    return redemptionRequestRepository.findByPartyTypeAndPartyCodeAndStatusIn(
        partyId.type(), partyId.code(), List.of(RESERVED, FROZEN, VERIFIED, PAYOUT_HELD));
  }

  @Transactional
  public void cancelRedemption(UUID id, AuthenticatedPerson authenticatedPerson) {
    RedemptionRequest request =
        redemptionRequestRepository
            .findByIdForUpdate(id)
            .orElseThrow(() -> new IllegalArgumentException("Redemption not found: id=" + id));
    PartyId requestParty = request.getPartyId();
    PartyId actorParty = PartyId.from(authenticatedPerson);

    if (!requestParty.equals(actorParty)) {
      throw new AccessDeniedException(
          "Redemption does not belong to party: id=" + id + ", party=" + actorParty);
    }

    if (requestParty.type() == PartyId.Type.LEGAL_ENTITY
        && !boardMembershipService.isBoardMember(
            authenticatedPerson.getPersonalCode(), requestParty.code())) {
      throw new AccessDeniedException(
          "Not a board member of company: personalCode="
              + authenticatedPerson.getPersonalCode()
              + ", registryCode="
              + requestParty.code());
    }

    if (!CANCELLABLE_STATUSES.contains(request.getStatus())) {
      log.info("Redemption not cancellable, ignoring: id={}, status={}", id, request.getStatus());
      return;
    }

    validateCancellationDeadline(request);

    savingsFundLedger.cancelRedemptionReservation(
        LedgerRefs.from(requestParty), request.getFundUnits(), request.getId());
    redemptionStatusService.changeStatus(id, CANCELLED);
    log.info(
        "Cancelled redemption request: id={}, userId={}, party={}",
        id,
        authenticatedPerson.getUserId(),
        requestParty);
  }

  private void validateCancellationDeadline(RedemptionRequest request) {
    Instant deadline = deadlinesService.getCancellationDeadline(request);
    Instant now = Instant.now(clock);

    if (now.isAfter(deadline)) {
      throw new IllegalStateException(
          "Cancellation deadline has passed: id="
              + request.getId()
              + ", deadline="
              + deadline
              + ", now="
              + now);
    }
  }

  private void validateOnboarding(AuthenticatedPerson authenticatedPerson) {
    PartyId partyId = PartyId.from(authenticatedPerson);
    if (partyId.type() == PartyId.Type.LEGAL_ENTITY
        && !boardMembershipService.isBoardMember(
            authenticatedPerson.getPersonalCode(), partyId.code())) {
      throw new AccessDeniedException(
          "Not a board member of company: personalCode="
              + authenticatedPerson.getPersonalCode()
              + ", registryCode="
              + partyId.code());
    }
    if (!savingsFundOnboardingService.isOnboardingCompleted(partyId)) {
      throw new IllegalStateException("Savings fund onboarding not completed: party=" + partyId);
    }
  }

  private void validateFundUnits(BigDecimal fundUnits, BigDecimal effectiveAvailable) {
    if (fundUnits.compareTo(effectiveAvailable) > 0) {
      throw new InsufficientFundUnitsException(fundUnits, effectiveAvailable);
    }

    if (fundUnits.compareTo(ZERO) <= 0) {
      throw new IllegalArgumentException("Fund units must be positive: " + fundUnits);
    }
  }

  private BigDecimal getEffectiveAvailableFundUnits(PartyId partyId) {
    return ledgerService
        .getPartyAccount(partyId.code(), LedgerRefs.partyType(partyId.type()), FUND_UNITS)
        .getBalance()
        .negate();
  }

  private void validateIbanBelongsToParty(String iban, PartyId partyId) {
    List<String> ibans = savingFundPaymentRepository.findWithdrawableIbans(partyId);
    if (ibans.contains(iban) || ibanWhitelistService.isWhitelisted(partyId, iban)) {
      return;
    }
    throw new IllegalArgumentException(
        "IBAN does not belong to party: iban=" + iban + ", party=" + partyId);
  }

  private void validateAmountPrecision(BigDecimal amount) {
    if (amount.scale() > 2) {
      throw new IllegalArgumentException(
          "Amount cannot have more than 2 decimal places: amount=" + amount);
    }
  }
}
