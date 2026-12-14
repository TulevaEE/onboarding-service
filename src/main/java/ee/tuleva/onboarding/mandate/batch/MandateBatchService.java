package ee.tuleva.onboarding.mandate.batch;

import static ee.tuleva.onboarding.pillar.Pillar.SECOND;
import static ee.tuleva.onboarding.signature.SignatureStatus.OUTSTANDING_TRANSACTION;
import static ee.tuleva.onboarding.signature.SignatureStatus.SIGNATURE;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toList;

import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.error.response.ErrorResponse;
import ee.tuleva.onboarding.error.response.ErrorsResponse;
import ee.tuleva.onboarding.mandate.MandateFileService;
import ee.tuleva.onboarding.mandate.WithdrawalReadiness;
import ee.tuleva.onboarding.mandate.batch.poller.MandateBatchProcessingPoller;
import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import ee.tuleva.onboarding.mandate.exception.InvalidMandateException;
import ee.tuleva.onboarding.mandate.exception.MandateProcessingException;
import ee.tuleva.onboarding.mandate.generic.GenericMandateService;
import ee.tuleva.onboarding.mandate.generic.MandateDto;
import ee.tuleva.onboarding.mandate.processor.MandateProcessorService;
import ee.tuleva.onboarding.personalcode.PersonalCode;
import ee.tuleva.onboarding.signature.IdCardSignatureSession;
import ee.tuleva.onboarding.signature.MobileIdSignatureSession;
import ee.tuleva.onboarding.signature.SignableEntity;
import ee.tuleva.onboarding.signature.SignatureFile;
import ee.tuleva.onboarding.signature.SignatureService;
import ee.tuleva.onboarding.signature.SignatureStateException;
import ee.tuleva.onboarding.signature.SignatureStatus;
import ee.tuleva.onboarding.signature.SmartIdSignatureSession;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserService;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class MandateBatchService {
  private final MandateBatchRepository mandateBatchRepository;

  private final MandateFileService mandateFileService;
  private final WithdrawalReadiness withdrawalReadiness;
  private final GenericMandateService genericMandateService;
  private final ApplicationEventPublisher applicationEventPublisher;
  private final UserService userService;
  private final SignatureService signService;
  private final MandateProcessorService mandateProcessor;
  private final MandateBatchProcessingPoller mandateBatchProcessingPoller;
  private final ClientConnection clientConnection;
  private final Clock clock;

  public Optional<MandateBatch> getByIdAndUser(Long id, User user) {
    var batch =
        mandateBatchRepository
            .findById(id)
            .filter(
                mandateBatch ->
                    mandateBatch.getMandates().stream()
                        .allMatch(mandate -> mandate.getUser().equals(user)));

    if (batch.isEmpty()) {
      log.error("Invalid user {} for mandate batch {}", user.getId(), id);
    }

    return batch;
  }

  public MandateBatch createMandateBatch(
      AuthenticatedPerson authenticatedPerson, MandateBatchDto mandateBatchDto) {

    if (authenticatedPerson.isRepresentingAnotherPerson()) {
      throw InvalidMandateException.representingAnotherPerson();
    }

    if (mandateBatchDto.getMandates().isEmpty()) {
      throw new IllegalArgumentException("Mandate batch must have at least one mandate");
    }

    if (mandateBatchDto.isWithdrawalBatch()) {
      var eligibility = withdrawalReadiness.forPerson(authenticatedPerson);

      if (eligibility.canWithdrawThirdPillarWithReducedTax()
          && !eligibility.hasReachedEarlyRetirementAge()) {
        var withdrawalBatchPillars = mandateBatchDto.getWithdrawalBatchPillars();

        if (withdrawalBatchPillars.contains(SECOND)) {
          throw new IllegalArgumentException(
              "Can only create third pillar withdrawals before retirement age");
        }
      } else if (!mandateBatchDto.isBatchOnlyThirdPillarPartialWithdrawal()
          && !eligibility.hasReachedEarlyRetirementAge()) {
        throw new IllegalArgumentException(
            "Can only do partial withdrawal from III pillar before early retirement age");
      }
    }

    var mandateBatch = MandateBatch.builder().status(MandateBatchStatus.INITIALIZED).build();

    var savedMandateBatch = mandateBatchRepository.save(mandateBatch);
    var mandates =
        mandateBatchDto.getMandates().stream()
            .map(
                mandateDto ->
                    genericMandateService.createGenericMandate(
                        authenticatedPerson, mandateDto, mandateBatch))
            .collect(toList());

    if (mandateBatchDto.isWithdrawalBatch()) {
      announceWithdrawalBatch(authenticatedPerson, mandateBatchDto, mandateBatch);
    }

    savedMandateBatch.setMandates(mandates);

    return mandateBatchRepository.save(mandateBatch);
  }

  private void announceWithdrawalBatch(
      AuthenticatedPerson authenticatedPerson,
      MandateBatchDto mandateBatchDto,
      MandateBatch mandateBatch) {
    try {
      int age = PersonalCode.getAge(authenticatedPerson.getPersonalCode());

      var pillars = mandateBatchDto.getWithdrawalBatchPillars();
      var withdrawalTypes =
          mandateBatchDto.getMandates().stream()
              .map(MandateDto::getMandateType)
              .collect(Collectors.toSet());

      applicationEventPublisher.publishEvent(
          new WithdrawalBatchCreated(
              age,
              pillars,
              withdrawalTypes,
              requireNonNull(
                  mandateBatch.getId(),
                  "Mandate batch was not assigned an id after save: mandateBatch="
                      + mandateBatch)));
    } catch (Exception e) {
      log.error("Failed to send mandate batch slack message with exception", e);
    }
  }

  public List<SignatureFile> getMandateBatchContentFiles(Long mandateBatchId, User user) {
    var mandateBatch = getByIdAndUser(mandateBatchId, user).orElseThrow();

    return mandateBatch.getMandates().stream()
        .map(mandateFileService::getMandateFiles)
        .flatMap(List::stream)
        .toList();
  }

  public SignatureStatus finalizeMobileSignature(
      Long userId, Long mandateBatchId, SmartIdSignatureSession session, Locale locale) {
    User user = userService.getById(userId).orElseThrow();
    MandateBatch mandateBatch = getByIdAndUser(mandateBatchId, user).orElseThrow();

    if (mandateBatch.isSigned()) {
      return processingStatus(mandateBatch);
    }

    var signedFile =
        Optional.ofNullable(
            signService.getSignedFile(session, signableMandateBatch(mandateBatchId)));
    return persistSignedFileIfPresentAndStartProcessing(user, mandateBatch, signedFile, locale);
  }

  public SignatureStatus finalizeMobileSignature(
      Long userId, Long mandateBatchId, MobileIdSignatureSession session, Locale locale) {
    User user = userService.getById(userId).orElseThrow();
    MandateBatch mandateBatch = getByIdAndUser(mandateBatchId, user).orElseThrow();

    if (mandateBatch.isSigned()) {
      return processingStatus(mandateBatch);
    }

    var signedFile =
        Optional.ofNullable(
            signService.getSignedFile(session, signableMandateBatch(mandateBatchId)));
    return persistSignedFileIfPresentAndStartProcessing(user, mandateBatch, signedFile, locale);
  }

  public SignatureStatus persistIdCardSignature(
      Long userId,
      Long mandateBatchId,
      IdCardSignatureSession session,
      String signature,
      Locale locale) {
    User user = userService.getById(userId).orElseThrow();
    MandateBatch mandateBatch = getByIdAndUser(mandateBatchId, user).orElseThrow();

    if (mandateBatch.isSigned()) {
      throw SignatureStateException.alreadySigned("Mandate batch", mandateBatchId);
    }
    byte[] signedFile =
        signService.getSignedFile(session, signableMandateBatch(mandateBatchId), signature);
    return persistSignedFileAndStartProcessing(user, mandateBatch, signedFile, locale);
  }

  public static SignableEntity signableMandateBatch(Long mandateBatchId) {
    return new SignableEntity("Mandate batch", mandateBatchId);
  }

  public SignatureStatus getIdCardSignatureStatus(Long userId, Long mandateBatchId) {
    User user = userService.getById(userId).orElseThrow();
    MandateBatch mandateBatch = getByIdAndUser(mandateBatchId, user).orElseThrow();

    if (!mandateBatch.isSigned()) {
      throw SignatureStateException.notSigned("Mandate batch", mandateBatchId);
    }
    return processingStatus(mandateBatch);
  }

  private SignatureStatus processingStatus(MandateBatch mandateBatch) {
    if (!mandateBatch.getMandates().stream().allMatch(mandateProcessor::isFinished)) {
      return OUTSTANDING_TRANSACTION;
    }
    handleMandateProcessingErrors(mandateBatch);
    return SIGNATURE;
  }

  private void handleMandateProcessingErrors(MandateBatch mandateBatch) {
    var mandates = mandateBatch.getMandates();

    List<ErrorResponse> errorResponses =
        mandates.stream()
            .map(mandate -> mandateProcessor.getErrors(mandate).getErrors())
            .flatMap(List::stream)
            .distinct()
            .toList();

    ErrorsResponse errorsResponse = new ErrorsResponse(errorResponses);

    if (errorsResponse.hasErrors()) {
      log.info("Mandate batch processing errors {}", errorsResponse);
      throw new MandateProcessingException(errorsResponse);
    }
  }

  private SignatureStatus persistSignedFileIfPresentAndStartProcessing(
      User user, MandateBatch mandateBatch, Optional<byte[]> signedFile, Locale locale) {
    signedFile.ifPresent(it -> persistSignedFileAndStartProcessing(user, mandateBatch, it, locale));

    return OUTSTANDING_TRANSACTION;
  }

  private SignatureStatus persistSignedFileAndStartProcessing(
      User user, MandateBatch mandateBatch, byte[] signedFile, Locale locale) {
    persistSignedFile(mandateBatch, signedFile);
    Instant signedAt = clock.instant();
    ClientOrigin signedFrom = null;
    try {
      startProcessingBatch(user, mandateBatch);
      signedFrom = clientConnection.origin();
      mandateBatchProcessingPoller.startPollingForBatchProcessingFinished(
          mandateBatch, locale, signedFrom);
    } finally {
      applicationEventPublisher.publishEvent(
          new MandateBatchSignatureStored(user, mandateBatch, locale, signedAt, signedFrom));
    }

    return OUTSTANDING_TRANSACTION;
  }

  private void startProcessingBatch(User user, MandateBatch mandateBatch) {
    log.info(
        "Start mandate batch processing user id {} and mandate batch id {}",
        user.getId(),
        mandateBatch.getId());

    mandateBatch.getMandates().forEach(mandate -> mandateProcessor.start(user, mandate));
  }

  private void persistSignedFile(MandateBatch mandateBatch, byte[] signedFile) {
    mandateBatch.setFile(signedFile);
    mandateBatch.setStatus(MandateBatchStatus.SIGNED);
    mandateBatchRepository.save(mandateBatch);
  }
}
