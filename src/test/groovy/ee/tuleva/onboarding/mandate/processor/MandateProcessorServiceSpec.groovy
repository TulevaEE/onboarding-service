package ee.tuleva.onboarding.mandate.processor

import ee.tuleva.onboarding.mandate.MandateGateway
import ee.tuleva.onboarding.error.response.ErrorsResponse
import ee.tuleva.onboarding.mandate.LegacyMandateSubmission
import ee.tuleva.onboarding.mandate.Mandate
import ee.tuleva.onboarding.mandate.MandateProcessResult
import ee.tuleva.onboarding.mandate.MandateRepository
import ee.tuleva.onboarding.mandate.MandateSubmissionCommand
import ee.tuleva.onboarding.user.User
import org.springframework.web.client.ResourceAccessException
import spock.lang.Specification
import spock.lang.Unroll

import static ee.tuleva.onboarding.applicationtype.ApplicationType.TRANSFER
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser
import static ee.tuleva.onboarding.mandate.MandateFixture.*
import static ee.tuleva.onboarding.mandate.MandateType.*
import static ee.tuleva.onboarding.country.CountryFixture.countryFixture

class MandateProcessorServiceSpec extends Specification {

  MandateProcessRepository mandateProcessRepository = Mock(MandateProcessRepository)
  MandateProcessErrorResolver mandateProcessErrorResolver = Mock(MandateProcessErrorResolver)
  MandateGateway mandateGateway = Mock(MandateGateway)
  MandateRepository mandateRepository = Mock(MandateRepository)

  MandateProcessorService service = new MandateProcessorService(
      mandateProcessRepository, mandateProcessErrorResolver, mandateGateway, mandateRepository)


  User sampleUser = sampleUser().build()
  Mandate sampleMandate = sampleMandate()

  @Unroll
  def "Start: starts processing mandate and saves mandate processes"() {
    given:
    Mandate mandate = sampleMandate()
    mandate.pillar = pillar
    mandate.address = address
    mandate.user = sampleUser
    def outcome = new MandateProcessResult.MandateProcessOutcome("processId1", true, null, null, null)
    def mandateResult = MandateProcessResult.builder().outcomes([outcome]).build()
    1 * mandateProcessRepository.findOneByProcessId(_) >> new MandateProcess()
    when:
    service.start(sampleUser, mandate)
    then:
    3 * mandateProcessRepository.save({ MandateProcess mandateProcess ->
      mandateProcess.mandate == mandate && mandateProcess.processId != null
    }) >> { args -> args[0] }
    1 * mandateGateway.sendMandate({ LegacyMandateSubmission submission ->
      submission.pillar() == mandate.pillar
      submission.address() == mandate.address
    }) >> mandateResult
    where:
    pillar | address
    2      | countryFixture().build()
    3      | null
  }

  def "Start: legacy mandate submission carries the future contribution isin, payment rate, transfer exchanges, email #email and phone #phoneNumber"() {
    given:
    User user = sampleUser().email(email).phoneNumber(phoneNumber).build()
    Mandate mandate = sampleMandate()
    mandate.paymentRate = BigDecimal.valueOf(4)
    mandate.user = user
    def outcome = new MandateProcessResult.MandateProcessOutcome("processId1", true, null, null, null)
    def mandateResult = MandateProcessResult.builder().outcomes([outcome]).build()
    mandateProcessRepository.save(_) >> { args -> args[0] }
    mandateProcessRepository.findOneByProcessId(_) >> new MandateProcess()
    when:
    service.start(user, mandate)
    then:
    1 * mandateGateway.sendMandate({ LegacyMandateSubmission submission ->
      submission.paymentRate() == mandate.paymentRate &&
          submission.futureContributionFundIsin() == futureContibutionFundIsin &&
          submission.email() == email &&
          submission.phoneNumber() == phoneNumber &&
          submission.fundTransferExchanges().size() == 3 &&
          submission.fundTransferExchanges().every { it.processId() != null } &&
          (submission.fundTransferExchanges()*.sourceFundIsin as Set) == (["EE3600019790", "AE123232337"] as Set) &&
          (submission.fundTransferExchanges()*.amount as Set) == ([new BigDecimal("0.2"), new BigDecimal("0.8"), new BigDecimal("1")] as Set) &&
          submission.fundTransferExchanges()*.targetFundIsin.every { it == futureContibutionFundIsin }
    }) >> mandateResult
    where:
    email                | phoneNumber
    "jordan@example.com" | "+37255555555"
    "jordan@example.com" | null
    null                 | "+37255555555"
    null                 | null
  }

  def "Start: persists the outcome success flag, error code and the EPIS reason in both languages onto the matching mandate process"() {
    given:
    Mandate mandate = sampleWithdrawalCancellationMandate()
    MandateProcess process = new MandateProcess()
    mandateRepository.findById(mandate.id) >> Optional.of(mandate)
    mandateProcessRepository.findOneByProcessId(_) >> process
    def outcome = new MandateProcessResult.MandateProcessOutcome(
        "1", false, 41265, "A retired person cannot submit this application.", "Pensionär ei saa seda avaldust esitada.")
    def response = MandateProcessResult.builder().outcomes([outcome]).build()
    when:
    service.start(sampleUser, mandate)
    then:
    1 * mandateGateway.sendMandateV2(_) >> response
    // one save() for the newly created MandateProcess, one for the finalized outcome below
    2 * mandateProcessRepository.save(_) >> { args -> args[0] }
    process.getSuccessful() == Optional.of(false)
    process.getErrorCode() == Optional.of(41265)
    process.errorMessage == "A retired person cannot submit this application."
    process.errorMessageEst == "Pensionär ei saa seda avaldust esitada."
  }

  def "Start: a failed call to EPIS leaves the outcome unknown, so no process is recorded as rejected and the failure reaches the caller"() {
    given:
    Mandate mandate = sampleWithdrawalCancellationMandate()
    mandateRepository.findById(mandate.id) >> Optional.of(mandate)
    mandateProcessRepository.save(_) >> { args -> args[0] }
    mandateGateway.sendMandateV2(_) >> { throw new ResourceAccessException("Connection reset") }
    when:
    service.start(sampleUser, mandate)
    then:
    thrown(ResourceAccessException)
    0 * mandateProcessRepository.save({ MandateProcess process -> process.isSuccessful().isPresent() })
  }

  def "Start: a legacy mandate that fails while being prepared closes the processes it already recorded as unsuccessful and is not sent"() {
    given:
    Mandate mandate = sampleMandate()
    mandate.user = sampleUser
    MandateProcess recordedTransfer = MandateProcess.builder().mandate(mandate).processId("1").type(TRANSFER).build()
    int saves = 0
    mandateProcessRepository.save(_) >> { args ->
      if (++saves == 2) {
        throw new IllegalStateException("database unavailable")
      }
      args[0]
    }
    mandateProcessRepository.findAllByMandate(mandate) >> [recordedTransfer]
    when:
    service.start(sampleUser, mandate)
    then:
    noExceptionThrown()
    0 * mandateGateway.sendMandate(_)
    1 * mandateProcessRepository.save({ MandateProcess process -> process.is(recordedTransfer) && process.getSuccessful() == Optional.of(false) })
  }

  def "Start: a mandate that fails before any process is recorded is not sent and start still returns"() {
    given:
    Mandate mandate = sampleWithdrawalCancellationMandate()
    mandateRepository.findById(mandate.id) >> Optional.empty()
    mandateProcessRepository.findAllByMandate(mandate) >> []
    when:
    service.start(sampleUser, mandate)
    then:
    noExceptionThrown()
    0 * mandateGateway.sendMandateV2(_)
  }

  def "Start: starts processing cancellation mandate and saves mandate processes"() {
    given:
    Mandate mandate = sampleWithdrawalCancellationMandate()
    mandate.address = countryFixture().build()
    mandate.user = sampleUser
    def response = MandateProcessResult.builder()
        .outcomes([new MandateProcessResult.MandateProcessOutcome("1", true, null, null, null)])
        .build()
    1 * mandateProcessRepository.findOneByProcessId(_) >> new MandateProcess()
    1 * mandateRepository.findById(mandate.id) >> Optional.ofNullable(mandate)
    when:
    service.start(sampleUser, mandate)
    then:
    1 * mandateProcessRepository.save({ MandateProcess mandateProcess ->
      mandateProcess.mandate == mandate && mandateProcess.processId != null
    }) >> { args -> args[0] }
    1 * mandateGateway.sendMandateV2({ MandateSubmissionCommand cmd ->
      cmd.submission().details().mandateType == WITHDRAWAL_CANCELLATION
    }) >> response
  }

  def "Start: processes mandate with payment rate and saves processes, email #email and phone #phoneNumber"() {
    given:
    User user = sampleUser().email(email).phoneNumber(phoneNumber).build()
    Mandate mandate = sampleMandateWithPaymentRate()
    mandate.address = countryFixture().build()
    mandate.user = user
    def response = MandateProcessResult.builder()
        .outcomes([new MandateProcessResult.MandateProcessOutcome("1", true, null, null, null)])
        .build()
    1 * mandateProcessRepository.findOneByProcessId(_) >> new MandateProcess()
    1 * mandateRepository.findById(mandate.id) >> Optional.ofNullable(mandate)
    when:
    service.start(user, mandate)
    then:
    1 * mandateProcessRepository.save({ MandateProcess mandateProcess ->
      mandateProcess.mandate == mandate && mandateProcess.processId != null
    }) >> { args -> args[0] }
    1 * mandateGateway.sendMandateV2({ MandateSubmissionCommand cmd ->
      cmd.submission().email() == email &&
          cmd.submission().phoneNumber() == phoneNumber &&
          cmd.submission().details().mandateType == PAYMENT_RATE_CHANGE
    }) >> response
    where:
    email                | phoneNumber
    "jordan@example.com" | "+37255555555"
    "jordan@example.com" | null
    null                 | "+37255555555"
    null                 | null
  }
//  def "Start: processes mandate with payment rate and saves processes"() {
//    given:
//    Mandate mandate = sampleMandateWithPaymentRate()
//    mandate.address = countryFixture().build()
//    mandate.user = sampleUser
//    def mandateResponse = new ApplicationResponseDTO()
//    def response = new ApplicationResponse()
//    mandateResponse.mandateResponses = [response]
//
//    1 * mandateProcessRepository.findOneByProcessId(_) >> new MandateProcess()
//    1 * mandateGateway.sendMandate({ MandateDto dto ->
//      dto.paymentRate.isPresent() && dto.paymentRate.get() == mandate.paymentRate
//    }) >> mandateResponse
//
//    when:
//    service.start(sampleUser, mandate)
//
//    then:
//    1 * mandateProcessRepository.save({ MandateProcess mandateProcess ->
//      mandateProcess.mandate == mandate && mandateProcess.processId != null
//    }) >> { args -> args[0] }
//  }


  def "IsFinished: processing is complete when all message processes are finished"() {
    given:
    1 * mandateProcessRepository.findAllByMandate(sampleMandate) >> sampleCompleteProcesses
    when:
    boolean isFinished = service.isFinished(sampleMandate)
    then:
    isFinished
  }

  def "IsFinished: processing is not complete when all message processes are not finished"() {
    given:
    1 * mandateProcessRepository.findAllByMandate(sampleMandate) >> sampleIncompleteProcesses
    when:
    boolean isFinished = service.isFinished(sampleMandate)
    then:
    !isFinished
  }

  def "getErrors: get errors response"() {
    given:
    ErrorsResponse sampleErrorsResponse = new ErrorsResponse([])

    1 * mandateProcessRepository.findAllByMandate(sampleMandate) >> sampleCompleteProcesses
    1 * mandateProcessErrorResolver.getErrors(sampleCompleteProcesses) >> sampleErrorsResponse
    when:
    ErrorsResponse errors = service.getErrors(sampleMandate)
    then:
    errors == sampleErrorsResponse
  }


  List<MandateProcess> sampleCompleteProcesses = [
      MandateProcess.builder().successful(true).build()
  ]

  List<MandateProcess> sampleIncompleteProcesses = [
      MandateProcess.builder().build()
  ]

}
