package ee.tuleva.onboarding.mandate.batch;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.auth.role.RoleType.PERSON;
import static ee.tuleva.onboarding.mandate.MandateFixture.*;
import static ee.tuleva.onboarding.mandate.MandateType.FUND_PENSION_OPENING;
import static ee.tuleva.onboarding.mandate.MandateType.PARTIAL_WITHDRAWAL;
import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.INITIALIZED;
import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.SIGNED;
import static ee.tuleva.onboarding.signature.SignatureStatus.OUTSTANDING_TRANSACTION;
import static ee.tuleva.onboarding.signature.SignatureStatus.SIGNATURE;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.auth.AuthenticatedPersonFixture;
import ee.tuleva.onboarding.auth.ClientConnection;
import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.auth.role.Role;
import ee.tuleva.onboarding.error.response.ErrorResponse;
import ee.tuleva.onboarding.error.response.ErrorsResponse;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.MandateFileService;
import ee.tuleva.onboarding.mandate.WithdrawalReadiness;
import ee.tuleva.onboarding.mandate.batch.poller.MandateBatchProcessingPoller;
import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import ee.tuleva.onboarding.mandate.exception.InvalidMandateException;
import ee.tuleva.onboarding.mandate.exception.MandateProcessingException;
import ee.tuleva.onboarding.mandate.generic.GenericMandateService;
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
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
public class MandateBatchServiceTest {

  private static final Instant SIGNED_AT = Instant.parse("2026-11-21T09:00:00Z");
  private static final ClientOrigin SIGNED_FROM =
      new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0");

  @Mock private MandateBatchRepository mandateBatchRepository;

  @Mock private MandateFileService mandateFileService;
  @Mock private GenericMandateService genericMandateService;
  @Mock private WithdrawalReadiness withdrawalReadiness;
  @Mock private UserService userService;
  @Mock private MandateProcessorService mandateProcessor;
  @Mock private MandateBatchProcessingPoller mandateBatchProcessingPoller;
  @Mock private ApplicationEventPublisher applicationEventPublisher;

  @Mock private SignatureService signService;
  @Mock private Clock clock;
  @Mock private ClientConnection clientConnection;

  @InjectMocks private MandateBatchService mandateBatchService;

  @Test
  @DisplayName("return MandateBatch by id and user when all mandates belong to the user")
  void returnMandateBatch() {
    var user = sampleUser().build();
    var mandate1 = sampleFundPensionOpeningMandate();
    var mandate2 = samplePartialWithdrawalMandate();

    var mandateBatch =
        MandateBatchFixture.aMandateBatch().mandates(List.of(mandate1, mandate2)).build();

    when(mandateBatchRepository.findById(any())).thenReturn(Optional.of(mandateBatch));

    Optional<MandateBatch> result = mandateBatchService.getByIdAndUser(1L, user);

    assertThat(result.isPresent()).isTrue();
  }

  @Test
  @DisplayName("return empty when all mandates do not match the user")
  void mandatesDontMatch() {
    var user = sampleUser().build();
    var differentUser = sampleUser().id(2L).build();

    var mandate1 = sampleFundPensionOpeningMandate();
    var mandate2 = samplePartialWithdrawalMandate();
    mandate2.setUser(differentUser);

    var mandateBatch =
        MandateBatchFixture.aMandateBatch().mandates(List.of(mandate1, mandate2)).build();

    when(mandateBatchRepository.findById(any())).thenReturn(Optional.of(mandateBatch));

    Optional<MandateBatch> result = mandateBatchService.getByIdAndUser(1L, user);

    assertThat(result).isEmpty();
  }

  @Test
  @DisplayName("return mandate batch content files for user")
  void getMandateBatchContentFiles() {
    var mandate1 = sampleFundPensionOpeningMandate();
    var mandate2 = samplePartialWithdrawalMandate();
    var user = mandate1.getUser();

    var mandateBatch =
        MandateBatchFixture.aMandateBatch().mandates(List.of(mandate1, mandate2)).build();

    when(mandateBatchRepository.findById(1L)).thenReturn(Optional.of(mandateBatch));

    when(mandateFileService.getMandateFiles(mandate1))
        .thenReturn(List.of(new SignatureFile("file.html", "text/html", new byte[0])));
    when(mandateFileService.getMandateFiles(mandate2))
        .thenReturn(List.of(new SignatureFile("file2.html", "text/html", new byte[0])));

    List<SignatureFile> result = mandateBatchService.getMandateBatchContentFiles(1L, user);

    assertThat(result.size()).isEqualTo(2);
  }

  @Test
  @DisplayName("throw exception when MandateBatch not found for user")
  void notFoundMandateBatch() {
    var user = sampleUser().build();

    when(mandateBatchRepository.findById(1L)).thenReturn(Optional.empty());

    assertThrows(
        NoSuchElementException.class,
        () -> mandateBatchService.getMandateBatchContentFiles(1L, user));
    verify(mandateBatchRepository, times(1)).findById(1L);
  }

  @Test
  @DisplayName("throws when creating empty MandateBatch")
  void createEmptyMandateBatch() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();

    var aMandateBatch = MandateBatch.builder().mandates(List.of()).status(INITIALIZED).build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    assertThrows(
        IllegalArgumentException.class,
        () -> mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto));
  }

  @Test
  void aBatchOfAPersonRepresentingAnotherPersonIsRefusedBeforeAnythingIsStored() {
    var representative =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build())
            .role(new Role(PERSON, "61506150006", "Child Name"))
            .build();
    var batch =
        MandateBatchDto.from(
            MandateBatchFixture.aMandateBatch()
                .mandates(List.of(sampleFundPensionOpeningMandate()))
                .build());

    assertThatThrownBy(() -> mandateBatchService.createMandateBatch(representative, batch))
        .isInstanceOfSatisfying(
            InvalidMandateException.class,
            refusal ->
                assertThat(refusal.getErrorsResponse().getErrors().getFirst().getCode())
                    .isEqualTo("invalid.mandate.representing.another.person"));
    verifyNoInteractions(mandateBatchRepository, genericMandateService);
  }

  @Test
  @DisplayName("create MandateBatch")
  void createMandateBatch() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aFundPensionOpeningMandate = sampleFundPensionOpeningMandate();

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aFundPensionOpeningMandate, aFundPensionOpeningMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(true, true);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);
    when(genericMandateService.createGenericMandate(any(), any(), any()))
        .thenReturn(aFundPensionOpeningMandate);
    when(mandateBatchRepository.save(
            argThat(mandateBatch -> mandateBatch.getStatus().equals(INITIALIZED))))
        .thenAnswer(
            invocation -> {
              MandateBatch savedBatch = invocation.getArgument(0);
              savedBatch.setId(1L);
              return savedBatch;
            });

    MandateBatch result =
        mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto);

    assertThat(result.getMandates().size()).isEqualTo(2);
    assertThat(result.getStatus()).isEqualTo(INITIALIZED);

    verify(applicationEventPublisher, times(1))
        .publishEvent(
            new WithdrawalBatchCreated(
                PersonalCode.getAge(authenticatedPerson.getPersonalCode()),
                aMandateBatchDto.getWithdrawalBatchPillars(),
                Set.of(FUND_PENSION_OPENING),
                1L));
  }

  @Test
  @DisplayName("create third pillar MandateBatch at 55+ with special case")
  void createMandateBatchThirdPillar55() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aFundPensionOpeningMandate =
        sampleFundPensionOpeningMandate(aThirdPillarFundPensionOpeningMandateDetails);

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aFundPensionOpeningMandate, aFundPensionOpeningMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(true, false);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);
    when(genericMandateService.createGenericMandate(any(), any(), any()))
        .thenReturn(aFundPensionOpeningMandate);
    when(mandateBatchRepository.save(
            argThat(mandateBatch -> mandateBatch.getStatus().equals(INITIALIZED))))
        .thenAnswer(
            invocation -> {
              MandateBatch savedBatch = invocation.getArgument(0);
              savedBatch.setId(1L);
              return savedBatch;
            });

    MandateBatch result =
        mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto);

    assertThat(result.getMandates().size()).isEqualTo(2);
    assertThat(result.getStatus()).isEqualTo(INITIALIZED);

    verify(applicationEventPublisher, times(1))
        .publishEvent(
            new WithdrawalBatchCreated(
                PersonalCode.getAge(authenticatedPerson.getPersonalCode()),
                aMandateBatchDto.getWithdrawalBatchPillars(),
                Set.of(FUND_PENSION_OPENING),
                1L));
  }

  @Test
  @DisplayName("throws when creating MandateBatch before early retirement age")
  void createMandateBatchBeforeRetirementAge() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aFundPensionOpeningMandate =
        sampleFundPensionOpeningMandate(aThirdPillarFundPensionOpeningMandateDetails);

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aFundPensionOpeningMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(false, false);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);

    assertThrows(
        IllegalArgumentException.class,
        () -> mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto));
  }

  @Test
  @DisplayName(
      "throws when creating second pillar MandateBatch before early retirement age with special case")
  void createSecondPillarMandateBatchBeforeRetirementAgeWithSpecialCase() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aFundPensionOpeningMandate = sampleFundPensionOpeningMandate();

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aFundPensionOpeningMandate, aFundPensionOpeningMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(true, false);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);

    assertThrows(
        IllegalArgumentException.class,
        () -> mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto));
  }

  @Test
  @DisplayName(
      "throws when creating third pillar fund pension MandateBatch before early retirement age")
  void throwsThirdPillarFundPensionBeforeRetirementAge() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aFundPensionOpeningMandate =
        sampleFundPensionOpeningMandate(aThirdPillarFundPensionOpeningMandateDetails);

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aFundPensionOpeningMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(false, false);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);

    assertThrows(
        IllegalArgumentException.class,
        () -> mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto));
  }

  @Test
  @DisplayName("allows single third pillar partial withdrawal application before retirement age")
  void thirdPillarPartialWithdrawalBeforeRetirementAge() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aThirdPillarPartialWithdrawalMandate =
        samplePartialWithdrawalMandate(aThirdPillarPartialWithdrawalMandateDetails);

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aThirdPillarPartialWithdrawalMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(false, false);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);

    when(genericMandateService.createGenericMandate(any(), any(), any()))
        .thenReturn(aThirdPillarPartialWithdrawalMandate);
    when(mandateBatchRepository.save(
            argThat(mandateBatch -> mandateBatch.getStatus().equals(INITIALIZED))))
        .thenAnswer(
            invocation -> {
              MandateBatch savedBatch = invocation.getArgument(0);
              savedBatch.setId(1L);
              return savedBatch;
            });

    MandateBatch result =
        mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto);

    assertThat(result.getMandates().size()).isEqualTo(1);
    assertThat(result.getStatus()).isEqualTo(INITIALIZED);
    verify(applicationEventPublisher, times(1))
        .publishEvent(
            new WithdrawalBatchCreated(
                PersonalCode.getAge(authenticatedPerson.getPersonalCode()),
                aMandateBatchDto.getWithdrawalBatchPillars(),
                Set.of(PARTIAL_WITHDRAWAL),
                1L));
  }

  @Test
  @DisplayName("slack message send failure does not block creation")
  void slackMessageThrows() {
    var authenticatedPerson =
        AuthenticatedPersonFixture.authenticatedPersonFromUser(sampleUser().build()).build();
    var aFundPensionOpeningMandate = sampleFundPensionOpeningMandate();

    var aMandateBatch =
        MandateBatch.builder()
            .mandates(List.of(aFundPensionOpeningMandate, aFundPensionOpeningMandate))
            .status(INITIALIZED)
            .build();
    var aMandateBatchDto = MandateBatchDto.from(aMandateBatch);

    var aWithdrawalReadiness = new WithdrawalReadiness.Readiness(true, true);

    when(withdrawalReadiness.forPerson(authenticatedPerson)).thenReturn(aWithdrawalReadiness);
    when(genericMandateService.createGenericMandate(any(), any(), any()))
        .thenReturn(aFundPensionOpeningMandate);
    when(mandateBatchRepository.save(
            argThat(mandateBatch -> mandateBatch.getStatus().equals(INITIALIZED))))
        .thenAnswer(
            invocation -> {
              MandateBatch savedBatch = invocation.getArgument(0);
              savedBatch.setId(1L);
              return savedBatch;
            });
    doThrow(new IllegalStateException())
        .when(applicationEventPublisher)
        .publishEvent(any(WithdrawalBatchCreated.class));

    MandateBatch result =
        mandateBatchService.createMandateBatch(authenticatedPerson, aMandateBatchDto);

    assertThat(result.getMandates().size()).isEqualTo(2);
    assertThat(result.getStatus()).isEqualTo(INITIALIZED);
  }

  User mockUser() {
    var user = sampleUser().build();
    when(userService.getById(user.getId())).thenReturn(Optional.of(user));

    return user;
  }

  @DisplayName("smart-id")
  @Nested
  class SmartIdTests {

    @Test
    @DisplayName(
        "finalizeSmartIdSignature handles signed mandate and all mandates processed successfully")
    void finalizeSmartIdSignatureHandlesSignedMandate_AllProcessed_Success() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);

      User user = mockUser();
      SmartIdSignatureSession session = mock(SmartIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(true);

      when(mandateProcessor.getErrors(mandate1)).thenReturn(new ErrorsResponse(List.of()));
      when(mandateProcessor.getErrors(mandate2)).thenReturn(new ErrorsResponse(List.of()));

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(SIGNATURE).isEqualTo(status);
      verifyNoInteractions(applicationEventPublisher);
      verify(signService, never()).getSignedFile(any(SmartIdSignatureSession.class), any());
    }

    @Test
    @DisplayName("finalizeSmartIdSignature handles signed mandate with processing errors")
    void finalizeSmartIdSignatureHandlesSignedMandate_WithProcessingErrors() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);

      var user = mockUser();
      SmartIdSignatureSession session = mock(SmartIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(true);

      List<ErrorResponse> errors =
          List.of(
              new ErrorResponse("ERROR_CODE_1", "Error message 1", null, List.of()),
              new ErrorResponse("ERROR_CODE_2", "Error message 2", null, List.of()));
      when(mandateProcessor.getErrors(mandate1)).thenReturn(new ErrorsResponse(List.of()));
      when(mandateProcessor.getErrors(mandate2)).thenReturn(new ErrorsResponse(errors));

      MandateProcessingException exception =
          assertThrows(
              MandateProcessingException.class,
              () ->
                  mandateBatchService.finalizeMobileSignature(
                      user.getId(), mandateBatch.getId(), session, Locale.ENGLISH));

      assertThat(exception).isNotNull();
      assertThat(errors.size()).isEqualTo(2);

      verifyNoInteractions(applicationEventPublisher);
      verify(signService, never()).getSignedFile(any(SmartIdSignatureSession.class), any());
    }

    @Test
    @DisplayName(
        "finalizeSmartIdSignature handles signed mandate but mandates are still processing")
    void finalizeSmartIdSignatureHandlesSignedMandate_MandatesStillProcessing() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);

      var user = mockUser();
      SmartIdSignatureSession session = mock(SmartIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(false);

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(OUTSTANDING_TRANSACTION).isEqualTo(status);
      verify(applicationEventPublisher, never()).publishEvent(any());
      verify(signService, never()).getSignedFile(any(SmartIdSignatureSession.class), any());
    }

    @Test
    @DisplayName("finalizeSmartIdSignature handles unsigned mandate with signed file")
    void finalizeSmartIdSignatureHandlesUnsignedMandate_WithSignedFile() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      byte[] signedFile = "signedFileBytes".getBytes();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(INITIALIZED);

      var user = mockUser();
      given(clock.instant()).willReturn(SIGNED_AT);
      given(clientConnection.origin()).willReturn(SIGNED_FROM);
      SmartIdSignatureSession session = mock(SmartIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(signService.getSignedFile(
              session, new SignableEntity("Mandate batch", mandateBatch.getId())))
          .thenReturn(signedFile);

      ArgumentCaptor<MandateBatch> mandateBatchCaptor = ArgumentCaptor.forClass(MandateBatch.class);

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(OUTSTANDING_TRANSACTION).isEqualTo(status);
      verify(mandateBatchRepository, times(1)).save(mandateBatchCaptor.capture());
      MandateBatch savedBatch = mandateBatchCaptor.getValue();
      assertThat(signedFile).isEqualTo(savedBatch.getFile());
      assertThat(SIGNED).isEqualTo(savedBatch.getStatus());
      verify(mandateProcessor, times(1)).start(user, mandate1);
      verify(mandateProcessor, times(1)).start(user, mandate2);
      verify(mandateBatchProcessingPoller, times(1))
          .startPollingForBatchProcessingFinished(mandateBatch, Locale.ENGLISH, SIGNED_FROM);
      verify(applicationEventPublisher)
          .publishEvent(
              new MandateBatchSignatureStored(
                  user, mandateBatch, Locale.ENGLISH, SIGNED_AT, SIGNED_FROM));
      verifyNoMoreInteractions(applicationEventPublisher);
    }

    @Test
    @DisplayName("finalizeSmartIdSignature handles unsigned mandate without signed file")
    void finalizeSmartIdSignatureHandlesUnsignedMandate_WithoutSignedFile() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(INITIALIZED);

      var user = mockUser();
      SmartIdSignatureSession session = mock(SmartIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(signService.getSignedFile(
              session, new SignableEntity("Mandate batch", mandateBatch.getId())))
          .thenReturn(null);

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(OUTSTANDING_TRANSACTION).isEqualTo(status);
      verify(signService, times(1))
          .getSignedFile(session, new SignableEntity("Mandate batch", mandateBatch.getId()));
      verify(mandateBatchRepository, never()).save(any());
      verify(mandateProcessor, never()).start(any(), any());
      verify(applicationEventPublisher, never()).publishEvent(any());
    }
  }

  @DisplayName("mobile id")
  @Nested
  class MobileIdTests {

    @Test
    @DisplayName(
        "finalizeMobileIdSignature handles signed mandate and all mandates processed successfully")
    void finalizeMobileIdSignatureHandlesSignedMandateAndAllMandatesProcessedSuccessfully() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);

      var user = mockUser();
      MobileIdSignatureSession session = mock(MobileIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(true);

      when(mandateProcessor.getErrors(mandate1)).thenReturn(new ErrorsResponse(List.of()));
      when(mandateProcessor.getErrors(mandate2)).thenReturn(new ErrorsResponse(List.of()));

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(SIGNATURE).isEqualTo(status);
      verifyNoInteractions(applicationEventPublisher);
      verify(signService, never()).getSignedFile(any(MobileIdSignatureSession.class), any());
    }

    @Test
    @DisplayName("finalizeMobileIdSignature handles signed mandate with processing errors")
    void finalizeMobileIdSignatureHandlesSignedMandateWithProcessingErrors() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);

      var user = mockUser();
      MobileIdSignatureSession session = mock(MobileIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(true);

      List<ErrorResponse> errors =
          List.of(
              new ErrorResponse("ERROR_CODE_1", "Error message 1", null, List.of()),
              new ErrorResponse("ERROR_CODE_2", "Error message 2", null, List.of()));
      when(mandateProcessor.getErrors(mandate1)).thenReturn(new ErrorsResponse(List.of()));
      when(mandateProcessor.getErrors(mandate2)).thenReturn(new ErrorsResponse(errors));

      MandateProcessingException exception =
          assertThrows(
              MandateProcessingException.class,
              () ->
                  mandateBatchService.finalizeMobileSignature(
                      user.getId(), mandateBatch.getId(), session, Locale.ENGLISH));

      assertThat(exception).isNotNull();
      assertThat(errors.size()).isEqualTo(2);

      verifyNoInteractions(applicationEventPublisher);
      verify(signService, never()).getSignedFile(any(MobileIdSignatureSession.class), any());
    }

    @Test
    @DisplayName(
        "finalizeMobileIdSignature handles signed mandate but mandates are still processing")
    void finalizeMobileIdSignatureHandlesSignedMandateButMandateIsNotProcessing() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);

      var user = mockUser();
      MobileIdSignatureSession session = mock(MobileIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(false);

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(OUTSTANDING_TRANSACTION).isEqualTo(status);
      verify(applicationEventPublisher, never()).publishEvent(any());
      verify(signService, never()).getSignedFile(any(MobileIdSignatureSession.class), any());
    }

    @Test
    @DisplayName("finalizeMobileIdSignature handles unsigned mandate with signed file")
    void finalizeMobileIdSignatureHandlesUnsignedMandateWithSignedFile() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      byte[] signedFile = "signedFileBytes".getBytes();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(INITIALIZED);

      var user = mockUser();
      given(clock.instant()).willReturn(SIGNED_AT);
      given(clientConnection.origin()).willReturn(SIGNED_FROM);
      MobileIdSignatureSession session = mock(MobileIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(signService.getSignedFile(
              session, new SignableEntity("Mandate batch", mandateBatch.getId())))
          .thenReturn(signedFile);

      ArgumentCaptor<MandateBatch> mandateBatchCaptor = ArgumentCaptor.forClass(MandateBatch.class);

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(OUTSTANDING_TRANSACTION).isEqualTo(status);
      verify(mandateBatchRepository, times(1)).save(mandateBatchCaptor.capture());
      MandateBatch savedBatch = mandateBatchCaptor.getValue();
      assertThat(signedFile).isEqualTo(savedBatch.getFile());
      assertThat(SIGNED).isEqualTo(savedBatch.getStatus());
      verify(mandateProcessor, times(1)).start(user, mandate1);
      verify(mandateProcessor, times(1)).start(user, mandate2);
      verify(mandateBatchProcessingPoller, times(1))
          .startPollingForBatchProcessingFinished(mandateBatch, Locale.ENGLISH, SIGNED_FROM);
      verify(applicationEventPublisher)
          .publishEvent(
              new MandateBatchSignatureStored(
                  user, mandateBatch, Locale.ENGLISH, SIGNED_AT, SIGNED_FROM));
      verifyNoMoreInteractions(applicationEventPublisher);
    }

    @Test
    @DisplayName("finalizeMobileIdSignature handles unsigned mandate without signed file")
    void finalizeMobileIdSignatureHandlesUnsignedMandateWithoutSignedFile() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();

      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(INITIALIZED);

      var user = mockUser();
      MobileIdSignatureSession session = mock(MobileIdSignatureSession.class);

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(signService.getSignedFile(
              session, new SignableEntity("Mandate batch", mandateBatch.getId())))
          .thenReturn(null);

      SignatureStatus status =
          mandateBatchService.finalizeMobileSignature(
              user.getId(), mandateBatch.getId(), session, Locale.ENGLISH);

      assertThat(OUTSTANDING_TRANSACTION).isEqualTo(status);
      verify(signService, times(1))
          .getSignedFile(session, new SignableEntity("Mandate batch", mandateBatch.getId()));
      verify(mandateBatchRepository, never()).save(any());
      verify(mandateProcessor, never()).start(any(), any());
      verify(applicationEventPublisher, never()).publishEvent(any());
    }
  }

  @DisplayName("id card")
  @Nested
  class IdCardTests {

    @Test
    void
        getIdCardSignatureStatusReturnsSignatureOnceAllMandatesAreProcessedWithoutNotifyingAgain() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();
      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);
      var user = mockUser();

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(true);
      when(mandateProcessor.getErrors(mandate1)).thenReturn(new ErrorsResponse(List.of()));
      when(mandateProcessor.getErrors(mandate2)).thenReturn(new ErrorsResponse(List.of()));

      SignatureStatus status =
          mandateBatchService.getIdCardSignatureStatus(user.getId(), mandateBatch.getId());

      assertThat(status).isEqualTo(SIGNATURE);
      verifyNoInteractions(applicationEventPublisher);
    }

    @Test
    void getIdCardSignatureStatusThrowsWhenMandatesWereProcessedWithErrors() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();
      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);
      var user = mockUser();

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(true);
      List<ErrorResponse> errors =
          List.of(
              new ErrorResponse("ERROR_CODE_1", "Error message 1", null, List.of()),
              new ErrorResponse("ERROR_CODE_2", "Error message 2", null, List.of()));
      when(mandateProcessor.getErrors(mandate1)).thenReturn(new ErrorsResponse(List.of()));
      when(mandateProcessor.getErrors(mandate2)).thenReturn(new ErrorsResponse(errors));

      assertThrows(
          MandateProcessingException.class,
          () -> mandateBatchService.getIdCardSignatureStatus(user.getId(), mandateBatch.getId()));

      verifyNoInteractions(applicationEventPublisher);
    }

    @Test
    void getIdCardSignatureStatusIsOutstandingWhileMandatesAreStillProcessing() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();
      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(SIGNED);
      var user = mockUser();

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(mandateProcessor.isFinished(mandate1)).thenReturn(true);
      when(mandateProcessor.isFinished(mandate2)).thenReturn(false);

      SignatureStatus status =
          mandateBatchService.getIdCardSignatureStatus(user.getId(), mandateBatch.getId());

      assertThat(status).isEqualTo(OUTSTANDING_TRANSACTION);
      verify(applicationEventPublisher, never()).publishEvent(any());
    }

    @Test
    void getIdCardSignatureStatusRejectsAnUnsignedBatch() {
      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(
              List.of(sampleFundPensionOpeningMandate(), samplePartialWithdrawalMandate()));
      mandateBatch.setStatus(INITIALIZED);
      var user = mockUser();

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      assertThrows(
          SignatureStateException.class,
          () -> mandateBatchService.getIdCardSignatureStatus(user.getId(), mandateBatch.getId()));

      verify(mandateProcessor, never()).isFinished(any());
      verify(applicationEventPublisher, never()).publishEvent(any());
    }

    @Test
    void persistIdCardSignaturePersistsTheSignedFileAndStartsProcessing() {
      Mandate mandate1 = sampleFundPensionOpeningMandate();
      Mandate mandate2 = samplePartialWithdrawalMandate();
      byte[] signedFile = "signedFileBytes".getBytes();
      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(List.of(mandate1, mandate2));
      mandateBatch.setStatus(INITIALIZED);
      var user = mockUser();
      given(clock.instant()).willReturn(SIGNED_AT);
      given(clientConnection.origin()).willReturn(SIGNED_FROM);
      IdCardSignatureSession session = IdCardSignatureSession.builder().build();

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));
      when(signService.getSignedFile(
              session, new SignableEntity("Mandate batch", mandateBatch.getId()), "signature"))
          .thenReturn(signedFile);

      SignatureStatus status =
          mandateBatchService.persistIdCardSignature(
              user.getId(), mandateBatch.getId(), session, "signature", Locale.ENGLISH);

      assertThat(status).isEqualTo(OUTSTANDING_TRANSACTION);
      verify(mandateBatchRepository, times(1)).save(mandateBatch);
      assertThat(mandateBatch.getFile()).isEqualTo(signedFile);
      assertThat(mandateBatch.getStatus()).isEqualTo(SIGNED);
      verify(mandateProcessor, times(1)).start(user, mandate1);
      verify(mandateProcessor, times(1)).start(user, mandate2);
      verify(mandateBatchProcessingPoller, times(1))
          .startPollingForBatchProcessingFinished(mandateBatch, Locale.ENGLISH, SIGNED_FROM);
      verify(applicationEventPublisher)
          .publishEvent(
              new MandateBatchSignatureStored(
                  user, mandateBatch, Locale.ENGLISH, SIGNED_AT, SIGNED_FROM));
      verifyNoMoreInteractions(applicationEventPublisher);
    }

    @Test
    void aSignedBatchIsSubmittedToPensionikeskusBeforeItIsAnnouncedSoASlowNoticeCannotHoldItUp() {
      Mandate mandate = samplePartialWithdrawalMandate();
      MandateBatch mandateBatch = MandateBatchFixture.aSavedMandateBatch(List.of(mandate));
      mandateBatch.setStatus(INITIALIZED);
      var user = mockUser();
      given(clock.instant()).willReturn(SIGNED_AT);
      given(clientConnection.origin()).willReturn(SIGNED_FROM);
      IdCardSignatureSession session = IdCardSignatureSession.builder().build();
      given(mandateBatchRepository.findById(mandateBatch.getId()))
          .willReturn(Optional.of(mandateBatch));
      given(
              signService.getSignedFile(
                  session, new SignableEntity("Mandate batch", mandateBatch.getId()), "signature"))
          .willReturn("signedFileBytes".getBytes());

      mandateBatchService.persistIdCardSignature(
          user.getId(), mandateBatch.getId(), session, "signature", Locale.ENGLISH);

      var inOrder =
          inOrder(
              mandateProcessor,
              clientConnection,
              mandateBatchProcessingPoller,
              applicationEventPublisher);
      then(mandateProcessor).should(inOrder).start(user, mandate);
      then(clientConnection).should(inOrder).origin();
      then(mandateBatchProcessingPoller)
          .should(inOrder)
          .startPollingForBatchProcessingFinished(mandateBatch, Locale.ENGLISH, SIGNED_FROM);
      then(applicationEventPublisher)
          .should(inOrder)
          .publishEvent(
              new MandateBatchSignatureStored(
                  user, mandateBatch, Locale.ENGLISH, SIGNED_AT, SIGNED_FROM));
    }

    @Test
    void aSignedBatchIsAnnouncedWithoutAnOriginWhenSubmittingItsApplicationsFailsBeforeItIsRead() {
      Mandate mandate = samplePartialWithdrawalMandate();
      MandateBatch mandateBatch = MandateBatchFixture.aSavedMandateBatch(List.of(mandate));
      mandateBatch.setStatus(INITIALIZED);
      var user = mockUser();
      given(clock.instant()).willReturn(SIGNED_AT);
      IdCardSignatureSession session = IdCardSignatureSession.builder().build();
      given(mandateBatchRepository.findById(mandateBatch.getId()))
          .willReturn(Optional.of(mandateBatch));
      given(
              signService.getSignedFile(
                  session, new SignableEntity("Mandate batch", mandateBatch.getId()), "signature"))
          .willReturn("signedFileBytes".getBytes());
      willThrow(new IllegalStateException()).given(mandateProcessor).start(user, mandate);

      assertThatThrownBy(
              () ->
                  mandateBatchService.persistIdCardSignature(
                      user.getId(), mandateBatch.getId(), session, "signature", Locale.ENGLISH))
          .isInstanceOf(IllegalStateException.class);

      then(applicationEventPublisher)
          .should()
          .publishEvent(
              new MandateBatchSignatureStored(user, mandateBatch, Locale.ENGLISH, SIGNED_AT, null));
      then(clientConnection).shouldHaveNoInteractions();
    }

    @Test
    void persistIdCardSignatureRejectsAnAlreadySignedBatch() {
      MandateBatch mandateBatch =
          MandateBatchFixture.aSavedMandateBatch(
              List.of(sampleFundPensionOpeningMandate(), samplePartialWithdrawalMandate()));
      mandateBatch.setStatus(SIGNED);
      var user = mockUser();
      IdCardSignatureSession session = IdCardSignatureSession.builder().build();

      when(mandateBatchRepository.findById(mandateBatch.getId()))
          .thenReturn(Optional.of(mandateBatch));

      assertThrows(
          SignatureStateException.class,
          () ->
              mandateBatchService.persistIdCardSignature(
                  user.getId(), mandateBatch.getId(), session, "signature", Locale.ENGLISH));

      verify(signService, never()).getSignedFile(any(IdCardSignatureSession.class), any(), any());
      verify(mandateBatchRepository, never()).save(any());
      verify(mandateProcessor, never()).start(any(), any());
      verify(applicationEventPublisher, never()).publishEvent(any());
    }
  }
}
