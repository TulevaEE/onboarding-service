package ee.tuleva.onboarding.mandate.email

import ee.tuleva.onboarding.fund.Fund
import ee.tuleva.onboarding.fund.manager.FundManager
import ee.tuleva.onboarding.nudge.NudgeDecision
import ee.tuleva.onboarding.mandate.batch.MandateBatchFixture
import com.microtripit.mandrillapp.lutung.view.MandrillMessage
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus
import ee.tuleva.onboarding.auth.principal.AuthenticationHolder
import ee.tuleva.onboarding.deadline.MandateDeadlinesService
import ee.tuleva.onboarding.fund.FundRepository
import ee.tuleva.onboarding.notification.email.EmailPersistenceService
import ee.tuleva.onboarding.notification.email.EmailService
import ee.tuleva.onboarding.notification.email.SecondPillarLetterScheduler
import ee.tuleva.onboarding.paymentrate.PaymentRates
import ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService
import spock.lang.Specification

import java.util.Optional

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser
import static ee.tuleva.onboarding.fund.Fund.RiskLevel.HIGH_RISK
import static ee.tuleva.onboarding.fund.Fund.RiskLevel.LOW_RISK
import static ee.tuleva.onboarding.conversion.ConversionResponseFixture.fullyConverted
import static ee.tuleva.onboarding.conversion.ConversionResponseFixture.notConverted
import static ee.tuleva.onboarding.deadline.MandateDeadlinesFixture.sampleDeadlines
import static ee.tuleva.onboarding.mandate.MandateContactDetailsFixture.contactDetailsFixture
import static ee.tuleva.onboarding.fund.FundFixture.lhv2ndPillarFund
import static ee.tuleva.onboarding.fund.FundFixture.tuleva2ndPillarStockFund
import static ee.tuleva.onboarding.mandate.MandateFixture.*
import static ee.tuleva.onboarding.notification.email.EmailType.*
import static ee.tuleva.onboarding.nudge.NudgeKey.*
import static ee.tuleva.onboarding.paymentrate.PaymentRatesFixture.samplePaymentRates
import static java.time.ZoneOffset.UTC
import static java.time.temporal.ChronoUnit.DAYS
import static java.time.temporal.ChronoUnit.HOURS


class MandateEmailServiceSpec extends Specification {

  EmailService emailService = Mock()
  EmailPersistenceService emailPersistenceService = Mock()
  FundRepository fundRepository = Mock()
  MandateDeadlinesService mandateDeadlinesService = Mock()
  SecondPillarPaymentRateService secondPillarPaymentRateService = Mock()
  AuthenticationHolder authenticationHolder = Mock()
  SecondPillarLetterScheduler secondPillarLetter = Mock()
  SecondPillarContributionMergeVars contributionMergeVars = Mock()
  def now = Instant.parse("2021-09-01T10:06:01Z")

  MandateEmailService mandateEmailService = new MandateEmailService(emailService,
      emailPersistenceService,
      Clock.fixed(now, UTC),
      fundRepository,
      mandateDeadlinesService,
      secondPillarPaymentRateService,
      authenticationHolder,
      secondPillarLetter,
      contributionMergeVars)

  def setup() {
    contributionMergeVars.of(_) >> [:]
    contributionMergeVars.of(_, _) >> [:]
  }

  def "tells a saver who pays no contributions that the fund selection waits for them to restart"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandate()
    def message = new MandrillMessage()

    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    fundRepository.findByIsin(_) >> tuleva2ndPillarStockFund()

    when:
    mandateEmailService.sendMandate(user, mandate, NudgeDecision.of(NONE), Locale.ENGLISH)

    then:
    1 * contributionMergeVars.of(user) >> [notContributing: true, rejoinPossibleFrom: "01.04.2027"]
    1 * emailService.newMandrillMessage(user.email, "second_pillar_mandate_en",
        { it.notContributing == true && it.rejoinPossibleFrom == "01.04.2027" && it.transferDate == "03.05.2021" },
        _, !null) >> message
    1 * emailService.send(user, message, "second_pillar_mandate_en") >> Optional.empty()
  }

  def "tells a saver who pays no contributions that the new rate waits for them to restart"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandateWithPaymentRate()
    def message = new MandrillMessage()
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()

    authenticationHolder.getAuthenticatedPerson() >> authenticatedPerson
    secondPillarPaymentRateService.getPaymentRates(authenticatedPerson) >> new PaymentRates(2, 6)
    def deadlines = sampleDeadlines()
    mandateDeadlinesService.getDeadlines() >> deadlines

    when:
    mandateEmailService.sendMandate(user, mandate, NudgeDecision.of(NONE), Locale.ENGLISH)

    then:
    1 * contributionMergeVars.of(user, deadlines.paymentRateFulfillmentDate) >>
        [notContributing: true, contributionRestartDate: "01.05.2027", restartsBeforeNewPaymentRate: true]
    0 * contributionMergeVars.of(_)
    1 * emailService.newMandrillMessage(user.email, "second_pillar_payment_rate_en",
        { it.notContributing == true && it.restartsBeforeNewPaymentRate == true && it.oldPaymentRate == 2 && it.newPaymentRate == 6 },
        _, !null) >> message
    1 * emailService.send(user, message, "second_pillar_payment_rate_en") >> Optional.empty()
  }

  def "leaves the rate date out of a leaver's contribution copy when the filed rate is the one already on record"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandateWithPaymentRate()
    def message = new MandrillMessage()
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()

    authenticationHolder.getAuthenticatedPerson() >> authenticatedPerson
    secondPillarPaymentRateService.getPaymentRates(authenticatedPerson) >> new PaymentRates(6, 6)
    mandateDeadlinesService.getDeadlines() >> sampleDeadlines()

    when:
    mandateEmailService.sendMandate(user, mandate, NudgeDecision.of(NONE), Locale.ENGLISH)

    then:
    1 * contributionMergeVars.of(user) >> [notContributing: true, contributionRestartDate: "01.05.2027"]
    0 * contributionMergeVars.of(_, _)
    1 * emailService.newMandrillMessage(user.email, "second_pillar_payment_rate_en",
        { it.contributionRestartDate == "01.05.2027" && !it.containsKey("restartsBeforeNewPaymentRate") },
        _, !null) >> message
    1 * emailService.send(user, message, "second_pillar_payment_rate_en") >> Optional.empty()
  }

  def "does not look up contributions for a cancellation, whose email says nothing about them"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleRejoinCancellationMandate()

    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()

    when:
    mandateEmailService.sendMandate(user, mandate, NudgeDecision.of(NONE), Locale.ENGLISH)

    then:
    0 * contributionMergeVars.of(_)
    0 * contributionMergeVars.of(_, _)
    1 * emailService.newMandrillMessage(user.email, "second_pillar_rejoin_cancellation_en", _, _, !null) >> new MandrillMessage()
    1 * emailService.send(user, _, "second_pillar_rejoin_cancellation_en") >> Optional.empty()
  }

  def "Send second pillar mandate email"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def mergeVars = [
        fname              : user.firstName,
        lname              : user.lastName,
        transferDate       : "03.05.2021",
        hasFundSelection   : true,
        hasFundTransfer    : true,
        selectedTulevaFund : true,
        selectedConservativeFund : false,
        selectedHighFeeFund : false,
    ] + decision.mergeVars(Locale.ENGLISH)
    def tags = ["mandate", "pillar_2", decision.tag()]
    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    fundRepository.findByIsin(_) >> tuleva2ndPillarStockFund()

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_mandate_en", mergeVars, tags, !null) >> message
    1 * emailService.send(user, message, "second_pillar_mandate_en") >> Optional.of(mandrillResponse)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse.id, SECOND_PILLAR_MANDATE, mandrillResponse.status, mandate.id, decision.tag())
  }

  def "a mandate email with no nudge carries no nudge tag"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandate()
    def message = new MandrillMessage()
    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    fundRepository.findByIsin(_) >> tuleva2ndPillarStockFund()

    when:
    mandateEmailService.sendMandate(user, mandate, NudgeDecision.of(NONE), Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_mandate_en", _, ["mandate", "pillar_2"], !null) >> message
    1 * emailService.send(user, message, "second_pillar_mandate_en") >> Optional.of(mandrillResponse)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse.id, SECOND_PILLAR_MANDATE, mandrillResponse.status, mandate.id, null)
  }

  def "warns about a high fee fund when the mandate chose another manager's expensive fund"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    fundRepository.findByIsin(_) >> lhv2ndPillarFund()

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_mandate_en",
        { it.selectedTulevaFund == false && it.selectedHighFeeFund == true && it.selectedFundFee == "1" },
        _, !null) >> message
    1 * emailService.send(user, message, "second_pillar_mandate_en") >> Optional.of(mandrillResponse)
  }

  def "still warns about an expensive fund when the mandate splits between Tuleva and another manager"() {
    given:
    def user = sampleUser().build()
    def conversion = notConverted()
    def contactDetails = contactDetailsFixture()
    def mandate = sampleMandate()
    mandate.fundTransferExchanges.last().targetFundIsin = "EE0000EXPENSIVE"
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    fundRepository.findByIsin("EE0000EXPENSIVE") >> lhv2ndPillarFund()
    fundRepository.findByIsin(futureContibutionFundIsin) >> tuleva2ndPillarStockFund()

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_mandate_en",
        { it.selectedTulevaFund == true && it.selectedHighFeeFund == true && it.selectedFundFee == "1" },
        _, !null) >> message
    1 * emailService.send(user, message, "second_pillar_mandate_en") >> Optional.of(mandrillResponse)
  }

  def "schedule third pillar payment reminder email"() {
    given:
    def user = sampleUser().build()
    def mandate = thirdPillarMandate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def mergeVars = [fname: user.firstName, lname: user.lastName, hasFundTransfer: true]
    def tags = ["pillar_3.1", "reminder"]
    def locale = Locale.ENGLISH
    def sendAt = now.plus(1, HOURS)
    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false

    when:
    mandateEmailService.sendMandate(user, mandate, decision, locale)

    then:
    1 * emailService.newMandrillMessage(user.email, "third_pillar_payment_reminder_mandate_en", mergeVars, tags, !null) >> message
    1 * emailService.send(user, message, "third_pillar_payment_reminder_mandate_en", sendAt) >> Optional.of(mandrillResponse)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse.id, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, mandrillResponse.status, mandate.id)
  }

  def "Send third pillar suggest second pillar email"() {
    given:
    def user = sampleUser().build()

    def decision = NudgeDecision.of(suggestPillar ? SECOND_PILLAR_TRANSFER : NONE)

    def mandate = thirdPillarMandate()
    def paymentReminder = new MandrillMessage()
    def locale = Locale.ENGLISH
    def mergeVars = [fname: user.firstName, lname: user.lastName]
    def mandrillResponse1 = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }
    def reminderMergeVars = mergeVars + [hasFundTransfer: true]
    1 * emailService.newMandrillMessage(user.email, "third_pillar_payment_reminder_mandate_en", reminderMergeVars, ["pillar_3.1", "reminder"], !null) >> paymentReminder
    1 * emailService.send(user, paymentReminder, "third_pillar_payment_reminder_mandate_en", now.plus(1, HOURS)) >> Optional.of(mandrillResponse1)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse1.id, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, mandrillResponse1.status, mandate.id)

    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false

    when:
    mandateEmailService.sendMandate(user, mandate, decision, locale)

    then:
    callCount * secondPillarLetter.schedule(user, locale, SecondPillarLetterScheduler.Trigger.MANDATE)

    where:
    suggestPillar | callCount
    true          | 1
    false         | 0
  }

  def "sends the payment reminder itself and hands the second pillar letter to its scheduler"() {
    given:
    def user = sampleUser().build()
    def decision = NudgeDecision.of(SECOND_PILLAR_TRANSFER)
    def mandate = thirdPillarMandate()
    emailService.newMandrillMessage(*_) >> new MandrillMessage()
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false

    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = UUID.randomUUID().toString()
      status = "sent"
    }

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.send(*_) >> Optional.of(mandrillResponse)
    1 * secondPillarLetter.schedule(user, Locale.ENGLISH, SecondPillarLetterScheduler.Trigger.MANDATE)
  }

  def "Send second pillar payment rate mandate email"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandateWithPaymentRate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()
    def samplePaymentRates = new PaymentRates(
        2, 6
    )

    def mergeVars = [
        fname                     : user.firstName,
        lname                     : user.lastName,
        paymentRateFulfillmentDate: "01.01.2022",
        newPaymentRate            : samplePaymentRates.pending.get(),
        oldPaymentRate            : samplePaymentRates.current,
        decreased                 : false,  // 6 > 2, so not decreased
        increased                 : true,   // 6 > 2, so increased
        maxPaymentRate            : true,   // 6 is the highest rate
    ] + decision.mergeVars(Locale.ENGLISH)

    authenticationHolder.getAuthenticatedPerson() >> authenticatedPerson
    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    secondPillarPaymentRateService.getPaymentRates(authenticatedPerson) >> samplePaymentRates
    mandateDeadlinesService.getDeadlines() >> sampleDeadlines()
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false

    def tags = ["mandate", "pillar_2", decision.tag()]

    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_payment_rate_en", mergeVars, tags, !null) >> message
    1 * emailService.send(user, message, "second_pillar_payment_rate_en") >> Optional.of(mandrillResponse)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse.id, SECOND_PILLAR_PAYMENT_RATE, mandrillResponse.status, mandate.id, decision.tag())
  }

  def "Send second pillar payment rate mandate email with decreased rate"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandateWithPaymentRate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()
    def samplePaymentRates = new PaymentRates(
        4, 2  // Decreasing from 4 to 2
    )

    def mergeVars = [
        fname                     : user.firstName,
        lname                     : user.lastName,
        paymentRateFulfillmentDate: "01.01.2022",
        newPaymentRate            : samplePaymentRates.pending.get(),
        oldPaymentRate            : samplePaymentRates.current,
        decreased                 : true,   // 2 < 4 and 2 == 2, so decreased
        increased                 : false,  // not increased
        maxPaymentRate            : false,  // 2 is not the highest rate
    ] + decision.mergeVars(Locale.ENGLISH)

    authenticationHolder.getAuthenticatedPerson() >> authenticatedPerson
    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    secondPillarPaymentRateService.getPaymentRates(authenticatedPerson) >> samplePaymentRates
    mandateDeadlinesService.getDeadlines() >> sampleDeadlines()
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false

    def tags = ["mandate", "pillar_2", decision.tag()]

    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_payment_rate_en", mergeVars, tags, !null) >> message
    1 * emailService.send(user, message, "second_pillar_payment_rate_en") >> Optional.of(mandrillResponse)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse.id, SECOND_PILLAR_PAYMENT_RATE, mandrillResponse.status, mandate.id, decision.tag())
  }

  def "Send second pillar payment rate mandate email, error when no pending rate"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandateWithPaymentRate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()
    def samplePaymentRates = new PaymentRates(
        2, null
    )

    authenticationHolder.getAuthenticatedPerson() >> authenticatedPerson
    mandateDeadlinesService.getDeadlines(mandate.createdDate) >> sampleDeadlines()
    secondPillarPaymentRateService.getPaymentRates(authenticatedPerson) >> samplePaymentRates
    mandateDeadlinesService.getDeadlines() >> sampleDeadlines()
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false


    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    thrown(NoSuchElementException)
  }

  def "does not send email when already sent today"() {
    given:
    def user = sampleUser().build()
    def mandate = thirdPillarMandate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false
    emailPersistenceService.hasMandateEmailsToday(user, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, mandate.id) >> true

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    0 * emailService.send(*_)
  }

  def "does not send email when email already present for mandate"() {
    given:
    def user = sampleUser().build()
    def mandate = thirdPillarMandate()
    def decision = NudgeDecision.of(THIRD_PILLAR_START)

    emailPersistenceService.hasEmailsForMandate(mandate.id) >> true

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    0 * emailService.send(*_)
  }

  def "does not send third pillar email when already sent today for a batched mandate"() {
    given:
    def user = sampleUser().build()
    def conversion = fullyConverted()
    def contactDetails = contactDetailsFixture()
    def mandate = thirdPillarMandate()
    def batch = MandateBatchFixture.aSavedMandateBatch([mandate])
    mandate.mandateBatch = batch
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false
    emailPersistenceService.hasMandateBatchEmailsToday(user, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, batch.id) >> true

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    0 * emailService.send(*_)
  }

  def "sends third pillar email for a batched mandate that has not emailed today"() {
    given:
    def user = sampleUser().build()
    def conversion = fullyConverted()
    def contactDetails = contactDetailsFixture()
    def mandate = thirdPillarMandate()
    def batch = MandateBatchFixture.aSavedMandateBatch([mandate])
    mandate.mandateBatch = batch
    def decision = NudgeDecision.of(THIRD_PILLAR_START)
    def message = new MandrillMessage()
    def sendAt = now.plus(1, HOURS)
    def mandrillResponse = new MandrillMessageStatus().tap {
      _id = "123"
      status = "sent"
    }
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false
    emailPersistenceService.hasMandateBatchEmailsToday(user, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, batch.id) >> false

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "third_pillar_payment_reminder_mandate_en", _, ["pillar_3.1", "reminder"], !null) >> message
    1 * emailService.send(user, message, "third_pillar_payment_reminder_mandate_en", sendAt) >> Optional.of(mandrillResponse)
    1 * emailPersistenceService.saveWithMandate(user, mandrillResponse.id, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, mandrillResponse.status, mandate.id)
  }

  private static String personalCodeForAge(int age) {
    def today = Clock.systemUTC().instant().atZone(ZoneId.systemDefault()).toLocalDate()
    def birthDate = today.minusYears(age)
    def centuryDigit = birthDate.year < 2000 ? "3" : "5"
    def tenDigits = String.format("%s%02d%02d%02d001",
        centuryDigit, birthDate.year % 100, birthDate.monthValue, birthDate.dayOfMonth)
    def digits = tenDigits.collect { it as int }
    def checksum = weightedMod11(digits, [1, 2, 3, 4, 5, 6, 7, 8, 9, 1])
    if (checksum == 10) {
      checksum = weightedMod11(digits, [3, 4, 5, 6, 7, 8, 9, 1, 2, 3])
      if (checksum == 10) {
        checksum = 0
      }
    }
    return tenDigits + checksum
  }

  private static int weightedMod11(List<Integer> digits, List<Integer> weights) {
    int sum = 0
    digits.eachWithIndex { d, i -> sum += d * weights[i] }
    return sum % 11
  }

  private static Fund foreignFund(Fund.RiskLevel riskLevel, BigDecimal ongoingChargesFigure) {
    Fund.builder()
        .isin("isin")
        .fundManager(FundManager.builder().id(1).name("LHV").build())
        .riskLevel(riskLevel)
        .ongoingChargesFigure(ongoingChargesFigure)
        .build()
  }

  def "selectedFundMergeVars flags a young investor's low risk fund pick"() {
    given:
    def mandate = emptyMandate().build()
    fundRepository.findByIsin("isin") >> fund
    def user = sampleUser().personalCode(personalCode).build()

    expect:
    mandateEmailService.selectedFundMergeVars(user, mandate, Locale.ENGLISH) == [
        selectedTulevaFund      : false,
        selectedConservativeFund: expectedConservative,
        selectedHighFeeFund     : false,
    ]

    where:
    personalCode                      | fund                                            || expectedConservative
    sampleUser().build().personalCode | null                                            || false
    sampleUser().build().personalCode | foreignFund(LOW_RISK, new BigDecimal("0.001"))  || true
    sampleUser().build().personalCode | foreignFund(HIGH_RISK, new BigDecimal("0.001")) || false
    personalCodeForAge(55)            | foreignFund(LOW_RISK, new BigDecimal("0.001"))  || false
  }

  def "selectedFundMergeVars flags a fund as high-fee from 0.3% ongoing charges upwards"() {
    given:
    def mandate = emptyMandate().build()
    fundRepository.findByIsin("isin") >> foreignFund(HIGH_RISK, ongoingChargesFigure)
    def user = sampleUser().build()

    expect:
    mandateEmailService.selectedFundMergeVars(user, mandate, Locale.ENGLISH).selectedHighFeeFund == expectedHighFee

    where:
    ongoingChargesFigure     || expectedHighFee
    new BigDecimal("0.0029") || false
    new BigDecimal("0.003")  || true
    new BigDecimal("0.0031") || true
  }

  def "selectedFundMergeVars formats the high fee percentage with a comma for Estonian and a dot otherwise"() {
    given:
    def mandate = emptyMandate().build()
    fundRepository.findByIsin("isin") >> foreignFund(HIGH_RISK, new BigDecimal("0.0123"))
    def user = sampleUser().build()

    expect:
    mandateEmailService.selectedFundMergeVars(user, mandate, locale).selectedFundFee == expectedFee

    where:
    locale           || expectedFee
    new Locale("et") || "1,23"
    Locale.ENGLISH   || "1.23"
  }

  def "a rate application back to the current #rate% is neither an increase nor a decrease"() {
    given:
    def user = sampleUser().build()
    def mandate = sampleMandateWithPaymentRate()
    def decision = NudgeDecision.of(NONE)
    def message = new MandrillMessage()
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()

    def mergeVars = [
        fname                     : user.firstName,
        lname                     : user.lastName,
        paymentRateFulfillmentDate: "01.01.2022",
        newPaymentRate            : rate,
        oldPaymentRate            : rate,
        decreased                 : false,
        increased                 : false,
        maxPaymentRate            : rate == 6,
    ] + decision.mergeVars(Locale.ENGLISH)

    authenticationHolder.getAuthenticatedPerson() >> authenticatedPerson
    secondPillarPaymentRateService.getPaymentRates(authenticatedPerson) >> new PaymentRates(rate, rate)
    mandateDeadlinesService.getDeadlines() >> sampleDeadlines()
    emailPersistenceService.hasEmailsForMandate(mandate.id) >> false

    when:
    mandateEmailService.sendMandate(user, mandate, decision, Locale.ENGLISH)

    then:
    1 * emailService.newMandrillMessage(user.email, "second_pillar_payment_rate_en", mergeVars, _, !null) >> message
    1 * emailService.send(user, message, "second_pillar_payment_rate_en") >> Optional.empty()

    where:
    rate << [2, 4, 6]
  }


}
