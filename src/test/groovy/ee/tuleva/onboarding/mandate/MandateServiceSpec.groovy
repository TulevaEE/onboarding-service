package ee.tuleva.onboarding.mandate

import ee.tuleva.onboarding.locale.LocaleService
import org.springframework.context.i18n.LocaleContextHolder
import ee.tuleva.onboarding.applicationtype.ApplicationType
import ee.tuleva.onboarding.auth.ClientConnection
import ee.tuleva.onboarding.auth.ClientOrigin
import ee.tuleva.onboarding.aml.exception.AmlChecksMissingException
import ee.tuleva.onboarding.auth.role.Role
import ee.tuleva.onboarding.conversion.UserConversionService
import ee.tuleva.onboarding.deadline.MandateDeadlinesService
import ee.tuleva.onboarding.deadline.PublicHolidays
import ee.tuleva.onboarding.mandate.MandateContacts
import ee.tuleva.onboarding.error.response.ErrorResponse
import ee.tuleva.onboarding.error.response.ErrorsResponse
import ee.tuleva.onboarding.fund.Fund
import ee.tuleva.onboarding.fund.FundRepository
import ee.tuleva.onboarding.conversion.ConversionDecorator
import ee.tuleva.onboarding.mandate.builder.CreateMandateCommandToMandateConverter
import ee.tuleva.onboarding.mandate.cancellation.CancellationMandateBuilder
import ee.tuleva.onboarding.mandate.cancellation.InvalidApplicationTypeException
import ee.tuleva.onboarding.mandate.command.CreateMandateCommand
import ee.tuleva.onboarding.paymentrate.PaymentRates
import ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService
import ee.tuleva.onboarding.mandate.content.MandateContentFile
import ee.tuleva.onboarding.mandate.event.AfterMandateSignedEvent
import ee.tuleva.onboarding.mandate.event.BeforeMandateCreatedEvent
import ee.tuleva.onboarding.mandate.exception.InvalidMandateException
import ee.tuleva.onboarding.mandate.exception.MandateProcessingException
import ee.tuleva.onboarding.mandate.processor.MandateProcessorService
import ee.tuleva.onboarding.signature.SignableEntity
import ee.tuleva.onboarding.signature.SignatureFile
import ee.tuleva.onboarding.signature.SignatureService
import ee.tuleva.onboarding.signature.SignatureStateException
import ee.tuleva.onboarding.signature.IdCardSignatureSession
import ee.tuleva.onboarding.signature.MobileIdSignatureSession
import ee.tuleva.onboarding.signature.SmartIdSignatureSession
import ee.tuleva.onboarding.user.User
import ee.tuleva.onboarding.user.UserService
import org.springframework.context.ApplicationEventPublisher
import spock.lang.Specification
import spock.lang.Unroll

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.authenticatedPersonFromUser
import static ee.tuleva.onboarding.auth.role.RoleType.PERSON
import static ee.tuleva.onboarding.conversion.ConversionResponseFixture.fullyConverted
import static ee.tuleva.onboarding.mandate.MandateContactDetailsFixture.contactDetailsFixture
import static ee.tuleva.onboarding.mandate.MandateFixture.*
import static ee.tuleva.onboarding.mandate.application.ApplicationSnapshotFixture.samplePendingRejoinApplicationDto
import static ee.tuleva.onboarding.mandate.application.ApplicationSnapshotFixture.sampleTransferApplicationDto
import static ee.tuleva.onboarding.applicationtype.ApplicationType.SELECTION
import static ee.tuleva.onboarding.signature.SignatureStatus.OUTSTANDING_TRANSACTION
import static ee.tuleva.onboarding.signature.SignatureStatus.SIGNATURE
import static ee.tuleva.onboarding.time.TestClockHolder.now
import static java.util.Locale.ENGLISH

class MandateServiceSpec extends Specification {

  static final Instant REJOIN_FILING_WINDOW_CLOSES = Instant.parse("2021-03-31T20:59:59.999999999Z")

  MandateRepository mandateRepository = Mock()
  SignatureService signService = Mock()
  FundRepository fundRepository = Mock()
  PensionAccountStatement pensionAccountStatement = Mock()
  SecondPillarPaymentRateService secondPillarPaymentRateService = Mock()
  CreateMandateCommandToMandateConverter converter = new CreateMandateCommandToMandateConverter(pensionAccountStatement, fundRepository, new ConversionDecorator(), secondPillarPaymentRateService)

  MandateProcessorService mandateProcessor = Mock()
  MandateFileService mandateFileService = Mock()
  UserService userService = Mock()
  MandateContacts mandateContacts = Mock()
  ApplicationEventPublisher eventPublisher = Mock()
  ClientConnection clientConnection = Mock()
  UserConversionService conversionService = Mock()
  MandateValidator mandateValidator = Mock()
  CancellationMandateBuilder cancellationMandateBuilder = Mock()

  MandateService service = serviceAt(now)

  Long sampleMandateId = 1L
  User sampleUser = sampleUser()

  def setup() {
    secondPillarPaymentRateService.getPaymentRates(_) >> new PaymentRates(4, null)
    userService.getById(sampleUser.id) >> Optional.of(sampleUser)
  }

  def cleanup() {
    LocaleContextHolder.resetLocaleContext()
  }

  def "save: records only the language of the request the mandate was created in"() {
    given:
    LocaleContextHolder.setLocale(Locale.forLanguageTag("en-GB"))
    def mandate = sampleMandate()
    mandateRepository.save(mandate) >> mandate

    when:
    def saved = service.save(sampleUser, mandate)

    then:
    saved.locale == ENGLISH
  }

  def "save: refuses a person representing another person before reading anything about either of them"() {
    given:
    def representative = authenticatedPersonFromUser(sampleUser)
        .role(new Role(PERSON, "61506150006", "Child Name"))
        .build()

    when:
    service.save(representative, sampleCreateMandateCommand())

    then:
    InvalidMandateException exception = thrown()
    exception.errorsResponse.errors.first().code == "invalid.mandate.representing.another.person"
    0 * mandateValidator.validate(_, _)
    0 * conversionService.getConversion(_)
    0 * mandateContacts.getContactDetails(_)
  }

  def "save: Converting create mandate command and persisting a mandate"() {
    given:
    1 * mandateRepository.save(_ as Mandate) >> { Mandate mandate ->
      return mandate
    }
    CreateMandateCommand createMandateCmd = sampleCreateMandateCommand()
    def person = authenticatedPersonFromUser(sampleUser).build()
    when:
    Mandate mandate = service.save(person, createMandateCmd)
    then:
    mandate.futureContributionFundIsin == Optional.of(createMandateCmd.futureContributionFundIsin)
    mandate.fundTransferExchanges.size() == createMandateCmd.fundTransferExchanges.size()
    mandate.fundTransferExchanges.first().sourceFundIsin ==
        createMandateCmd.fundTransferExchanges.first().sourceFundIsin

    mandate.fundTransferExchanges.first().targetFundIsin ==
        createMandateCmd.fundTransferExchanges.first().targetFundIsin

    mandate.fundTransferExchanges.first().amount ==
        createMandateCmd.fundTransferExchanges.first().amount
    1 * mandateContacts.getContactDetails(sampleUser) >> contactDetailsFixture()
    1 * fundRepository.findByIsin(createMandateCmd.futureContributionFundIsin) >> Fund.builder().pillar(2).build()
    1 * eventPublisher.publishEvent(_ as BeforeMandateCreatedEvent)
    1 * conversionService.getConversion(sampleUser) >> fullyConverted()
    1 * mandateValidator.validate(createMandateCmd, person)
  }

  def "save: Create mandate with missing aml checks fails"() {
    given:
    CreateMandateCommand createMandateCmd = sampleCreateMandateCommand()
    def person = authenticatedPersonFromUser(sampleUser).build()
    when:
    service.save(person, createMandateCmd)
    then:
    AmlChecksMissingException exception = thrown()
    exception.errorsResponse.errors.first().code == "invalid.mandate.checks.missing"
    0 * mandateRepository.save(_)
    1 * eventPublisher.publishEvent(_ as BeforeMandateCreatedEvent) >> { throw AmlChecksMissingException.newInstance() }
    1 * fundRepository.findByIsin(createMandateCmd.futureContributionFundIsin) >> Fund.builder().pillar(2).build()
    1 * conversionService.getConversion(sampleUser) >> fullyConverted()
    1 * mandateContacts.getContactDetails(sampleUser) >> contactDetailsFixture()
    1 * mandateValidator.validate(createMandateCmd, person)
  }

  def "save: saves cancellation mandate"() {
    given:
    def user = sampleUser
    def person = authenticatedPersonFromUser(user).build()
    def conversion = fullyConverted()
    def contactDetails = contactDetailsFixture()
    def applicationToCancel = sampleTransferApplicationDto()
    def mandate = sampleMandate()
    def savedMandate = sampleMandate()

    1 * conversionService.getConversion(user) >> conversion
    1 * mandateContacts.getContactDetails(user) >> contactDetails
    1 * cancellationMandateBuilder.build(applicationToCancel, person, user, conversion, contactDetails) >> mandate

    when:
    def result = service.saveCancellation(person, applicationToCancel)

    then:
    1 * mandateRepository.save(mandate) >> savedMandate
    result == savedMandate
  }

  def "save: saves a mandate that cancels a pending rejoin"() {
    given:
    def user = sampleUser
    def person = authenticatedPersonFromUser(user).build()
    def conversion = fullyConverted()
    def contactDetails = contactDetailsFixture()
    def applicationToCancel = samplePendingRejoinApplicationDto()
    def mandate = sampleRejoinCancellationMandate()
    def savedMandate = sampleRejoinCancellationMandate()

    1 * conversionService.getConversion(user) >> conversion
    1 * mandateContacts.getContactDetails(user) >> contactDetails
    1 * cancellationMandateBuilder.build(applicationToCancel, person, user, conversion, contactDetails) >> mandate

    when:
    def result = service.saveCancellation(person, applicationToCancel)

    then:
    1 * mandateRepository.save(mandate) >> savedMandate
    result == savedMandate
  }

  def "save: validates application type to cancel before saving"() {
    given:
    def user = sampleUser
    def person = authenticatedPersonFromUser(user).build()
    def applicationToCancel = sampleTransferApplicationDto()
    applicationToCancel.type = SELECTION

    when:
    service.saveCancellation(person, applicationToCancel)

    then:
    thrown(InvalidApplicationTypeException)
  }

  def "mobile id signing works"() {
    given:
    def user = sampleUser()
    def signatureSession = MobileIdSignatureSession.builder().build()
    def mandate = sampleMandate()

    1 * mandateRepository.findByIdAndUserId(sampleMandateId, user.id) >> mandate
    1 * mandateFileService.getMandateFiles(mandate) >> sampleFiles()
    1 * signService.startMobileIdSign(new SignableEntity("Mandate", sampleMandateId), _ as List<SignatureFile>, user.personalCode, user.phoneNumber) >>
        signatureSession

    when:
    def session = service.mobileIdSign(sampleMandateId, user.id, user.phoneNumber)

    then:
    session == signatureSession
  }

  def "smart id signing works"() {
    given:
    def user = sampleUser()
    def authenticatedPerson = authenticatedPersonFromUser(user).build()
    def signatureSession = new SmartIdSignatureSession(null, null, null)
    def mandate = sampleMandate()

    1 * mandateRepository.findByIdAndUserId(sampleMandateId, user.id) >> mandate
    1 * mandateFileService.getMandateFiles(mandate) >> sampleFiles()
    1 * signService.startSmartIdSign(new SignableEntity("Mandate", sampleMandateId), _ as List<SignatureFile>, authenticatedPerson) >>
        signatureSession

    when:
    def session = service.smartIdSign(sampleMandateId, authenticatedPerson)

    then:
    session == signatureSession
  }

  @Unroll
  def "#signingMethod: refuses to start signing a rejoin cancellation once the rejoin's filing window has closed, as Pensionikeskus would take it for a new leave application"() {
    given:
    def service = serviceAt(REJOIN_FILING_WINDOW_CLOSES.plusNanos(1))
    mandateRepository.findByIdAndUserId(sampleMandateId, sampleUser.id) >> sampleRejoinCancellationMandate()

    when:
    startSigning(service, sampleMandateId, sampleUser)

    then:
    def refusal = thrown(InvalidMandateException)
    refusal.errorsResponse == InvalidMandateException.rejoinCancellationDeadlinePassed().errorsResponse
    0 * signService._

    where:
    signingMethod | startSigning
    "Mobile-ID"   | { MandateService mandateService, Long mandateId, User user -> mandateService.mobileIdSign(mandateId, user.id, user.phoneNumber) }
    "Smart-ID"    | { MandateService mandateService, Long mandateId, User user -> mandateService.smartIdSign(mandateId, authenticatedPersonFromUser(user).build()) }
    "ID card"     | { MandateService mandateService, Long mandateId, User user -> mandateService.idCardSign(mandateId, user.id, sampleStartIdCardSignCommand("signingCertificate")) }
  }

  @Unroll
  def "#signingMethod: starts signing a rejoin cancellation at the last instant of the rejoin's filing window"() {
    given:
    def service = serviceAt(REJOIN_FILING_WINDOW_CLOSES)
    def cancellation = sampleRejoinCancellationMandate()
    mandateRepository.findByIdAndUserId(sampleMandateId, sampleUser.id) >> cancellation
    mandateFileService.getMandateFiles(cancellation) >> sampleFiles()

    when:
    startSigning(service, sampleMandateId, sampleUser)

    then:
    1 * signService._

    where:
    signingMethod | startSigning
    "Mobile-ID"   | { MandateService mandateService, Long mandateId, User user -> mandateService.mobileIdSign(mandateId, user.id, user.phoneNumber) }
    "Smart-ID"    | { MandateService mandateService, Long mandateId, User user -> mandateService.smartIdSign(mandateId, authenticatedPersonFromUser(user).build()) }
    "ID card"     | { MandateService mandateService, Long mandateId, User user -> mandateService.idCardSign(mandateId, user.id, sampleStartIdCardSignCommand("signingCertificate")) }
  }

  @Unroll
  def "#signingMethod: starts signing a mandate other than a rejoin cancellation however long after it was drafted"() {
    given:
    def service = serviceAt(REJOIN_FILING_WINDOW_CLOSES.plus(Duration.ofDays(365)))
    def transfer = sampleMandate()
    mandateRepository.findByIdAndUserId(sampleMandateId, sampleUser.id) >> transfer
    mandateFileService.getMandateFiles(transfer) >> sampleFiles()

    when:
    startSigning(service, sampleMandateId, sampleUser)

    then:
    1 * signService._

    where:
    signingMethod | startSigning
    "Mobile-ID"   | { MandateService mandateService, Long mandateId, User user -> mandateService.mobileIdSign(mandateId, user.id, user.phoneNumber) }
    "Smart-ID"    | { MandateService mandateService, Long mandateId, User user -> mandateService.smartIdSign(mandateId, authenticatedPersonFromUser(user).build()) }
    "ID card"     | { MandateService mandateService, Long mandateId, User user -> mandateService.idCardSign(mandateId, user.id, sampleStartIdCardSignCommand("signingCertificate")) }
  }

  def "finalizeSmartIdSignature: get correct status if currently signing mandate"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    def signatureSession = new SmartIdSignatureSession(null, null, null)

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> null

    when:
    def status = service.finalizeSmartIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    status == OUTSTANDING_TRANSACTION
  }

  def "finalizeSmartIdSignature: get correct status if currently signed a mandate and start processing"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    byte[] sampleFile = "file".getBytes()
    def signatureSession = new SmartIdSignatureSession(null, null, null)

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> sampleFile
    1 * mandateRepository.save({ Mandate it -> it.mandate.get() == sampleFile }) >> sampleMandate

    when:
    def status = service.finalizeSmartIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    1 * mandateProcessor.start(sampleUser, sampleMandate)
    status == OUTSTANDING_TRANSACTION
  }

  def "finalizeSmartIdSignature: notifies and invalidates the EPIS cache in the poll that stores the signed file"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    byte[] sampleFile = "file".getBytes()
    def signatureSession = new SmartIdSignatureSession(null, null, null)

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> sampleFile
    1 * mandateRepository.save(sampleMandate) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    def status = service.finalizeSmartIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    1 * mandateProcessor.start(sampleUser, sampleMandate)
    1 * mandateContacts.clearCache(sampleUser)
    1 * eventPublisher.publishEvent({ AfterMandateSignedEvent event ->
      event.user == sampleUser
      event.mandate == sampleMandate
    })
    status == SIGNATURE
  }

  def "finalizeSmartIdSignature: announces the signed mandate with the address, country and browser it was signed from"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    def signatureSession = new SmartIdSignatureSession(null, null, null)
    def origin = new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0")
    clientConnection.origin() >> origin
    mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> "file".getBytes()
    mandateRepository.save(sampleMandate) >> sampleMandate
    mandateProcessor.isFinished(sampleMandate) >> true
    mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    service.finalizeSmartIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    1 * eventPublisher.publishEvent({ AfterMandateSignedEvent event -> event.origin == origin })
  }

  def "finalizeSmartIdSignature: answers signature for a processed mandate without notifying again"() {
    given:
    Mandate sampleMandate = sampleMandate()
    def signatureSession = new SmartIdSignatureSession(null, null, null)

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    def status = service.finalizeSmartIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    status == SIGNATURE
    0 * mandateContacts.clearCache(_)
    0 * eventPublisher.publishEvent(_)
  }

  def "get: returns the mandate by id"() {
    given:
    Mandate mandate = sampleMandate()
    1 * mandateRepository.findById(mandate.id) >> Optional.of(mandate)

    expect:
    service.get(mandate.id) == mandate
  }

  def "get: throws when no mandate exists with the given id"() {
    given:
    1 * mandateRepository.findById(999L) >> Optional.empty()

    when:
    service.get(999L)

    then:
    thrown(IllegalStateException)
  }

  def "finalizeMobileIdSignature: get correct status if currently signing mandate"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    def signatureSession = MobileIdSignatureSession.builder().build()

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> null

    when:
    def status = service.finalizeMobileIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    status == OUTSTANDING_TRANSACTION
  }

  def "finalizeMobileIdSignature: get correct status if currently signed a mandate and start processing"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    byte[] sampleFile = "file".getBytes()
    def signatureSession = MobileIdSignatureSession.builder().build()

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> sampleFile
    1 * mandateRepository.save({ Mandate it -> it.mandate.get() == sampleFile }) >> sampleMandate

    when:
    def status = service.finalizeMobileIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    1 * mandateProcessor.start(sampleUser, sampleMandate)
    status == OUTSTANDING_TRANSACTION
  }

  def "finalizeMobileIdSignature: get correct status if mandate is signed and being processed"() {
    given:
    Mandate sampleMandate = sampleMandate()
    def signatureSession = MobileIdSignatureSession.builder().build()

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> false
    0 * eventPublisher.publishEvent(_)

    when:
    def status = service.finalizeMobileIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    status == OUTSTANDING_TRANSACTION
  }

  def "finalizeMobileIdSignature: notifies and invalidates the EPIS cache in the poll that stores the signed file"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    byte[] sampleFile = "file".getBytes()
    def signatureSession = MobileIdSignatureSession.builder().build()

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id)) >> sampleFile
    1 * mandateRepository.save(sampleMandate) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    def status = service.finalizeMobileIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    1 * mandateProcessor.start(sampleUser, sampleMandate)
    1 * mandateContacts.clearCache(sampleUser)
    1 * eventPublisher.publishEvent({ AfterMandateSignedEvent event ->
      event.user == sampleUser
      event.mandate == sampleMandate
    })
    status == SIGNATURE
  }

  def "finalizeMobileIdSignature: answers signature for a processed mandate without notifying again"() {
    given:
    Mandate sampleMandate = sampleMandate()
    def signatureSession = MobileIdSignatureSession.builder().build()

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    def status = service.finalizeMobileIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    status == SIGNATURE
    0 * mandateContacts.clearCache(_)
    0 * eventPublisher.publishEvent(_)
  }

  def "finalizeMobileIdSignature: throw exception if mandate is signed and processed and has errors"() {
    given:
    Mandate sampleMandate = sampleMandate()
    def signatureSession = MobileIdSignatureSession.builder().build()

    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleErrorsResponse
    0 * eventPublisher.publishEvent(_)

    when:
    service.finalizeMobileIdSignature(sampleUser.id, sampleMandate.id, signatureSession, ENGLISH)

    then:
    thrown MandateProcessingException

  }

  def "id card signing works"() {
    given:
    def signatureSession = IdCardSignatureSession.builder().build()
    def mandate = sampleMandate()

    1 * mandateRepository.findByIdAndUserId(sampleMandateId, sampleUser.id) >> mandate
    1 * mandateFileService.getMandateFiles(mandate) >> sampleFiles()
    1 * signService.startIdCardSign(
        new SignableEntity("Mandate", sampleMandateId), _ as List<SignatureFile>, "signingCertificate", ["SHA-256"], sampleUser.personalCode) >> signatureSession

    when:
    def session = service.idCardSign(sampleMandateId, sampleUser.id, sampleStartIdCardSignCommand("signingCertificate"))

    then:
    session == signatureSession
  }

  def "persistIdCardSignature: persists the signed file and starts processing"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    def signatureSession = IdCardSignatureSession.builder().build()
    byte[] sampleFile = "file".getBytes()
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id), "signature") >> sampleFile
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateRepository.save({ Mandate it -> it.mandate.get() == sampleFile }) >> sampleMandate
    0 * eventPublisher.publishEvent(_)

    when:
    def status = service.persistIdCardSignature(sampleUser.id, sampleMandate.id, signatureSession, "signature", ENGLISH)

    then:
    1 * mandateProcessor.start(sampleUser, sampleMandate)
    status == OUTSTANDING_TRANSACTION
  }

  def "persistIdCardSignature: notifies and invalidates the EPIS cache once the processing it started has finished"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    def signatureSession = IdCardSignatureSession.builder().build()
    byte[] sampleFile = "file".getBytes()
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id), "signature") >> sampleFile
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateRepository.save(sampleMandate) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    def status = service.persistIdCardSignature(sampleUser.id, sampleMandate.id, signatureSession, "signature", ENGLISH)

    then:
    1 * mandateProcessor.start(sampleUser, sampleMandate)
    1 * mandateContacts.clearCache(sampleUser)
    1 * eventPublisher.publishEvent({ AfterMandateSignedEvent event ->
      event.user == sampleUser
      event.mandate == sampleMandate
    })
    status == SIGNATURE
  }

  def "persistIdCardSignature: throws without notifying when the processing it started failed"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    def signatureSession = IdCardSignatureSession.builder().build()
    1 * signService.getSignedFile(signatureSession, new SignableEntity("Mandate", sampleMandate.id), "signature") >> "file".getBytes()
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleErrorsResponse
    0 * eventPublisher.publishEvent(_)

    when:
    service.persistIdCardSignature(sampleUser.id, sampleMandate.id, signatureSession, "signature", ENGLISH)

    then:
    thrown MandateProcessingException
  }

  def "persistIdCardSignature: rejects a mandate that is already signed"() {
    given:
    Mandate sampleMandate = sampleMandate()
    def signatureSession = IdCardSignatureSession.builder().build()
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    0 * signService.getSignedFile(_, _, _)
    0 * mandateProcessor.start(_, _)

    when:
    service.persistIdCardSignature(sampleUser.id, sampleMandate.id, signatureSession, "signature", ENGLISH)

    then:
    thrown(SignatureStateException)
  }

  def "getIdCardSignatureStatus: rejects a mandate that is not signed"() {
    given:
    Mandate sampleMandate = sampleUnsignedMandate()
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    0 * eventPublisher.publishEvent(_)

    when:
    service.getIdCardSignatureStatus(sampleUser.id, sampleMandate.id)

    then:
    thrown(SignatureStateException)
  }

  def "getIdCardSignatureStatus: outstanding while the signed mandate is being processed"() {
    given:
    Mandate sampleMandate = sampleMandate()
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> false
    0 * eventPublisher.publishEvent(_)

    when:
    def status = service.getIdCardSignatureStatus(sampleUser.id, sampleMandate.id)

    then:
    status == OUTSTANDING_TRANSACTION
  }

  def "getIdCardSignatureStatus: answers signature for a processed mandate without notifying again"() {
    given:
    Mandate sampleMandate = sampleMandate()
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleEmptyErrorsResponse

    when:
    def status = service.getIdCardSignatureStatus(sampleUser.id, sampleMandate.id)

    then:
    status == SIGNATURE
    0 * mandateContacts.clearCache(_)
    0 * eventPublisher.publishEvent(_)
  }

  def "getIdCardSignatureStatus: throws when the mandate was processed with errors"() {
    given:
    Mandate sampleMandate = sampleMandate()
    1 * mandateRepository.findByIdAndUserId(sampleMandate.id, sampleUser.id) >> sampleMandate
    1 * mandateProcessor.isFinished(sampleMandate) >> true
    1 * mandateProcessor.getErrors(sampleMandate) >> sampleErrorsResponse
    0 * eventPublisher.publishEvent(_)

    when:
    service.getIdCardSignatureStatus(sampleUser.id, sampleMandate.id)

    then:
    thrown MandateProcessingException
  }

  User sampleUser() {
    return User.builder()
        .id(999)
        .personalCode("38501010002")
        .phoneNumber("5555555")
        .build()
  }

  ErrorsResponse sampleErrorsResponse = new ErrorsResponse([ErrorResponse.builder().code('sampe.error').build()])
  ErrorsResponse sampleEmptyErrorsResponse = new ErrorsResponse([])

  private List<MandateContentFile> sampleFiles() {
    return [new MandateContentFile("file",  "file".getBytes())]
  }

  private MandateService serviceAt(Instant instant) {
    def estonianClock = Clock.fixed(instant, ZoneId.of("Europe/Tallinn"))
    return new MandateService(mandateRepository, signService, converter, mandateProcessor, cancellationMandateBuilder,
        mandateFileService, userService, mandateContacts, eventPublisher, clientConnection, conversionService, mandateValidator, new LocaleService(),
        new MandateDeadlinesService(estonianClock, new PublicHolidays()), estonianClock)
  }

}
