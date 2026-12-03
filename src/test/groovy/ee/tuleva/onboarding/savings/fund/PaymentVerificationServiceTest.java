package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.aml.ScreeningOutcome.CLEAR;
import static ee.tuleva.onboarding.aml.ScreeningOutcome.PEP_HIT;
import static ee.tuleva.onboarding.aml.ScreeningOutcome.SANCTION_HIT;
import static ee.tuleva.onboarding.aml.ScreeningOutcome.UNAVAILABLE;
import static ee.tuleva.onboarding.party.PartyId.Type.LEGAL_ENTITY;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.FROZEN;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.TO_BE_RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.aml.SanctionAndPepScreener;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import ee.tuleva.onboarding.company.Company;
import ee.tuleva.onboarding.company.CompanyRepository;
import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.event.TrackableEventType;
import ee.tuleva.onboarding.event.TrackableSystemEvent;
import ee.tuleva.onboarding.kyb.CompanySanctionCheck;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.party.ParentChildLinkService;
import ee.tuleva.onboarding.party.Party;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.party.PartyLookup;
import ee.tuleva.onboarding.party.PartyResolver;
import ee.tuleva.onboarding.payment.event.SavingsPaymentFailedEvent;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import ee.tuleva.onboarding.savings.fund.notification.SanctionedPaymentFrozenEvent;
import ee.tuleva.onboarding.savings.fund.notification.UnattributedPaymentEvent;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

class PaymentVerificationServiceTest {

  SavingFundPaymentRepository savingFundPaymentRepository = mock(SavingFundPaymentRepository.class);
  UserRepository userRepository = mock(UserRepository.class);
  CompanyRepository companyRepository = mock(CompanyRepository.class);
  SavingsFundOnboardingService savingsFundOnboardingService =
      mock(SavingsFundOnboardingService.class);
  SavingsFundLedger savingsFundLedger = mock(SavingsFundLedger.class);
  ApplicationEventPublisher applicationEventPublisher = mock(ApplicationEventPublisher.class);

  record NamedParty(String code, String name) implements Party {}

  PartyResolver partyResolver =
      new PartyResolver(
          List.of(
              new PartyLookup(
                  PERSON,
                  code ->
                      userRepository
                          .findByPersonalCode(code)
                          .map(user -> new NamedParty(user.code(), user.name()))),
              new PartyLookup(LEGAL_ENTITY, companyRepository::findByRegistryCode)));
  ParentChildLinkService parentChildLinkService = mock(ParentChildLinkService.class);
  SanctionAndPepScreener sanctionAndPepScreener = mock(SanctionAndPepScreener.class);
  CompanySanctionCheck companySanctionCheck = mock(CompanySanctionCheck.class);

  PaymentVerificationService service =
      new PaymentVerificationService(
          savingFundPaymentRepository,
          userRepository,
          savingsFundLedger,
          applicationEventPublisher,
          new PaymentFactsCollector(
              savingsFundOnboardingService,
              new NameMatcher(),
              partyResolver,
              parentChildLinkService,
              new PaymentPartyScreener(
                  sanctionAndPepScreener, companySanctionCheck, userRepository)));

  @BeforeEach
  void everyoneScreensClear() {
    given(sanctionAndPepScreener.screeningOutcome(any(User.class))).willReturn(CLEAR);
    given(sanctionAndPepScreener.screeningOutcome(any(Person.class), anySet())).willReturn(CLEAR);
    given(companySanctionCheck.screeningOutcome(anyString(), any())).willReturn(CLEAR);
    given(sanctionAndPepScreener.nameScreeningOutcome(anyString())).willReturn(CLEAR);
  }

  @Test
  void process_payerWithoutACodeNamedUnlikeTheClient_isScreenedByNameAsAThirdParty() {
    var payment = createPayment(null, "61506150006, 1759300000, ABCDEF");
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    verify(sanctionAndPepScreener).nameScreeningOutcome("PÄRT ÕLEKÕRS");
    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
  }

  @Test
  void process_sanctionedPayerWithoutACode_payingIntoAChildsAccount_isFrozenForTheChild() {
    var payment = createPayment(null, "61506150006, 1759300000, ABCDEF");
    givenAnOnboardedChild("61506150006");
    given(sanctionAndPepScreener.nameScreeningOutcome("PÄRT ÕLEKÕRS")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.SANCTION_HIT);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), null);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(applicationEventPublisher)
        .publishEvent(new SanctionedPaymentFrozenEvent(payment.getId(), payment.getAmount()));
  }

  @Test
  void process_sanctionedPayerWithoutACodeNamedUnlikeTheAdultClient_isFrozenInsteadOfReturned() {
    var payment =
        createPayment(null, "for user 48806046007").toBuilder().remitterName("IVAN IVANOV").build();
    givenAnOnboardedUser("48806046007");
    given(sanctionAndPepScreener.nameScreeningOutcome("IVAN IVANOV")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.SANCTION_HIT);
    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void
      process_sanctionedCompanyNamedPayerWithoutACode_payingIntoAPersonsAccount_isFrozenInsteadOfReturned() {
    var payment =
        createPayment(null, "for user 48806046007").toBuilder().remitterName("MAASIKAS OÜ").build();
    givenAnOnboardedUser("48806046007");
    given(sanctionAndPepScreener.nameScreeningOutcome("MAASIKAS OÜ")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.SANCTION_HIT);
    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void
      process_sanctionedPayerWithoutACodePayingForSomeoneWhoIsNotAClient_isFrozenInsteadOfReturned() {
    var payment = createPayment(null, "for user 48806046007");
    given(sanctionAndPepScreener.nameScreeningOutcome("PÄRT ÕLEKÕRS")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.SANCTION_HIT);
    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_politicallyExposedPayerWithoutACode_isRecordedOnThePaymentWhichIsVerified() {
    var payment = createPayment(null, "61506150006, 1759300000, ABCDEF");
    givenAnOnboardedChild("61506150006");
    given(sanctionAndPepScreener.nameScreeningOutcome("PÄRT ÕLEKÕRS")).willReturn(PEP_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.PEP_HIT);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), null);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_nameScreeningUnavailable_paymentStaysReceivedWithNothingRecorded() {
    var payment = createPayment(null, "61506150006, 1759300000, ABCDEF");
    givenAnOnboardedChild("61506150006");
    given(sanctionAndPepScreener.nameScreeningOutcome("PÄRT ÕLEKÕRS")).willReturn(UNAVAILABLE);

    service.process(payment);

    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_payerWithoutACodeNamedAsTheClientWithoutDiacritics_isScreenedOnceAsTheClient() {
    var payment =
        createPayment(null, "to user 37508295796").toBuilder().remitterName("Part Olekors").build();
    var user = givenAnOnboardedUser("37508295796");

    service.process(payment);

    verify(sanctionAndPepScreener).screeningOutcome(user);
    verifyNoMoreInteractions(sanctionAndPepScreener);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_payerWithoutACodeNamedNinetyPercentLikeTheClient_isScreenedAsTheClientNotByName() {
    var payment =
        createPayment(null, "to user 37508295796").toBuilder()
            .remitterName("PART OLEKORSS")
            .build();
    var user = givenAnOnboardedUser("37508295796");
    given(sanctionAndPepScreener.screeningOutcome(user)).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(sanctionAndPepScreener).screeningOutcome(user);
    verifyNoMoreInteractions(sanctionAndPepScreener);
    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_payerWithoutACodeOrAName_isNotScreened() {
    var payment =
        createPayment(null, "61506150006, 1759300000, ABCDEF").toBuilder()
            .remitterName(null)
            .build();
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    verify(sanctionAndPepScreener, never()).nameScreeningOutcome(anyString());
    verify(savingFundPaymentRepository, never()).recordPayerNameScreening(any(), any());
  }

  @Test
  void process_sanctionedUnitHolder_paymentIsFrozenInsteadOfVerified() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user = givenAnOnboardedUser("37508295796");
    given(sanctionAndPepScreener.screeningOutcome(user)).willReturn(SANCTION_HIT);

    service.process(payment);

    var inOrder = inOrder(savingFundPaymentRepository);
    inOrder
        .verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    inOrder.verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verifyNoMoreInteractions(savingsFundLedger);
    verify(applicationEventPublisher)
        .publishEvent(new SanctionedPaymentFrozenEvent(payment.getId(), payment.getAmount()));
    verifyNoMoreInteractions(applicationEventPublisher);
  }

  @Test
  void process_screeningUnavailable_paymentStaysReceivedForTheNextRun() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user = givenAnOnboardedUser("37508295796");
    given(sanctionAndPepScreener.screeningOutcome(user)).willReturn(UNAVAILABLE);

    service.process(payment);

    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_politicallyExposedUnitHolder_paymentIsVerified() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user = givenAnOnboardedUser("37508295796");
    given(sanctionAndPepScreener.screeningOutcome(user)).willReturn(PEP_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
  }

  @Test
  void process_guardianPayingForAChild_screensTheChildWhoseUnitsWouldBeIssued() {
    var parentCode = "38812121215";
    var childCode = "61506150006";
    var payment = createPayment(parentCode, "for child " + childCode);
    var child = givenAnOnboardedUser(childCode);
    given(parentChildLinkService.hasRestrictedLegalCapacity(childCode, LocalDate.of(2025, 10, 1)))
        .willReturn(true);
    given(parentChildLinkService.isGuardian(parentCode, childCode)).willReturn(true);
    given(sanctionAndPepScreener.screeningOutcome(child)).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, childCode), true);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_onboardedCompanyPayingIntoItsOwnAccount_isScreenedByItsRegisteredNameAndVerified() {
    var payment = givenAnOnboardedCompanyPayingIntoItsOwnAccount();

    service.process(payment);

    verify(companySanctionCheck).screeningOutcome("14118923", "Tuleva AS");
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoInteractions(sanctionAndPepScreener);
  }

  @Test
  void process_sanctionedCompanyPayingIntoItsOwnAccount_isFrozenInsteadOfVerified() {
    var payment = givenAnOnboardedCompanyPayingIntoItsOwnAccount();
    given(companySanctionCheck.screeningOutcome("14118923", "Tuleva AS")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(LEGAL_ENTITY, "14118923"), false);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verifyNoMoreInteractions(savingsFundLedger);
    verify(applicationEventPublisher)
        .publishEvent(new SanctionedPaymentFrozenEvent(payment.getId(), payment.getAmount()));
    verifyNoMoreInteractions(applicationEventPublisher);
  }

  @Test
  void process_politicallyExposedCompanyPayingIntoItsOwnAccount_isVerified() {
    var payment = givenAnOnboardedCompanyPayingIntoItsOwnAccount();
    given(companySanctionCheck.screeningOutcome("14118923", "Tuleva AS")).willReturn(PEP_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
  }

  @Test
  void process_companyScreeningUnavailable_paymentStaysReceivedForTheNextRun() {
    var payment = givenAnOnboardedCompanyPayingIntoItsOwnAccount();
    given(companySanctionCheck.screeningOutcome("14118923", "Tuleva AS")).willReturn(UNAVAILABLE);

    service.process(payment);

    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_sanctionedCompanyPayingWithoutItsCodeIntoItsOwnAccount_isFrozen() {
    var payment =
        createPayment(null, "company 12345678").toBuilder().remitterName("MAASIKAS OÜ").build();
    var company = Company.builder().registryCode("12345678").name("Maasikas OÜ").build();
    given(companyRepository.findByRegistryCode("12345678")).willReturn(Optional.of(company));
    given(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "12345678")))
        .willReturn(true);
    given(companySanctionCheck.screeningOutcome("12345678", "Maasikas OÜ"))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(LEGAL_ENTITY, "12345678"), false);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_sanctionedCompanyPayingIntoAPersonsAccount_isFrozenInsteadOfReturned() {
    var payment =
        createPayment("12345678", "for user 48806046007").toBuilder()
            .remitterName("MAASIKAS OÜ")
            .build();
    given(companySanctionCheck.screeningOutcome("12345678", "MAASIKAS OÜ"))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_sanctionedPersonPayingIntoAnotherAdultsAccount_isFrozenInsteadOfReturned() {
    var payment = createPayment("37508295796", "for user 48806046007");
    given(
            sanctionAndPepScreener.screeningOutcome(
                new PersonImpl("37508295796", "PÄRT", "ÕLEKÕRS"), Set.of()))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_sanctionedPayerWhoIsNotAClient_isFrozenInsteadOfReturned() {
    var payment = createPayment("37508295796", "to user 37508295796");
    given(
            sanctionAndPepScreener.screeningOutcome(
                new PersonImpl("37508295796", "PÄRT", "ÕLEKÕRS"), Set.of()))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_payerScreeningUnavailableForAPaymentThatWouldBeReturned_paymentStaysReceived() {
    var payment = createPayment("37508295796", "for user 48806046007");
    given(sanctionAndPepScreener.screeningOutcome(any(Person.class), anySet()))
        .willReturn(UNAVAILABLE);

    service.process(payment);

    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_payerScreenedWithTheCitizenshipsRecordedForThem() {
    var payer = new PersonImpl("37508295796", "PÄRT", "ÕLEKÕRS");
    var payment = createPayment("37508295796", "for user 48806046007");
    var citizenships = Set.of(Country.builder().countryCode("FI").build());
    given(sanctionAndPepScreener.recordedCitizenships(payer)).willReturn(citizenships);
    given(sanctionAndPepScreener.screeningOutcome(payer, citizenships)).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
  }

  @Test
  void process_payerWhoIsNotAUserIsScreenedByAllButTheLastWordOfTheirNameAsTheFirstName() {
    var payment =
        createPayment("37508295796", "for user 48806046007").toBuilder()
            .remitterName(" MARI  ANN MAASIKAS ")
            .build();
    given(
            sanctionAndPepScreener.screeningOutcome(
                new PersonImpl("37508295796", "MARI ANN", "MAASIKAS"), Set.of()))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
  }

  @Test
  void process_payerWhoIsNotAUserNamedSurnameFirstWithAComma_isScreenedByTheWordsOfTheName() {
    var payment =
        createPayment("37508295796", "for user 48806046007").toBuilder()
            .remitterName("ÕLEKÕRS, PÄRT")
            .build();
    given(
            sanctionAndPepScreener.screeningOutcome(
                new PersonImpl("37508295796", "ÕLEKÕRS", "PÄRT"), Set.of()))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
  }

  @Test
  void process_payerWhoIsNotAUserWithoutAFirstAndLastName_paymentStaysReceived() {
    var payment =
        createPayment("37508295796", "for user 48806046007").toBuilder()
            .remitterName("ÕLEKÕRS")
            .build();

    service.process(payment);

    verify(sanctionAndPepScreener, never()).screeningOutcome(any(Person.class), anySet());
    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_payerWhoIsNotAUserWithoutAName_paymentStaysReceived() {
    var payment =
        createPayment("37508295796", "for user 48806046007").toBuilder().remitterName(null).build();

    service.process(payment);

    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_sanctionedUnrelatedAdultPayingIntoAChildsAccount_isFrozenForTheChild() {
    var payment = createPayment("37508295796", "for user 61506150006");
    givenAnOnboardedChild("61506150006");
    given(
            sanctionAndPepScreener.screeningOutcome(
                new PersonImpl("37508295796", "PÄRT", "ÕLEKÕRS"), Set.of()))
        .willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), true);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_sanctionedGuardianPayingForAChild_isFrozenForTheChild() {
    var guardianCode = "38812121215";
    var childCode = "61506150006";
    var payment = createPayment(guardianCode, "for child " + childCode);
    var guardian = givenAnOnboardedUser(guardianCode);
    givenAnOnboardedChild(childCode);
    given(parentChildLinkService.isGuardian(guardianCode, childCode)).willReturn(true);
    given(sanctionAndPepScreener.screeningOutcome(guardian)).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, childCode), true);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_holderPayingIntoTheirOwnAccount_isScreenedOnceAsThePayer() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user = givenAnOnboardedUser("37508295796");

    service.process(payment);

    verify(sanctionAndPepScreener).screeningOutcome(user);
    verify(sanctionAndPepScreener, never()).screeningOutcome(any(Person.class), anySet());
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
  }

  private SavingFundPayment givenAnOnboardedCompanyPayingIntoItsOwnAccount() {
    var company = Company.builder().registryCode("14118923").name("Tuleva AS").build();
    given(companyRepository.findByRegistryCode("14118923")).willReturn(Optional.of(company));
    given(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "14118923")))
        .willReturn(true);
    return createPayment("14118923", "company 14118923").toBuilder()
        .remitterName("TULEVA AS")
        .build();
  }

  private void assertFrozenWithoutAnAccountInsteadOfReturned(SavingFundPayment payment) {
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), FROZEN);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verifyNoMoreInteractions(savingsFundLedger);
    verify(applicationEventPublisher)
        .publishEvent(new SanctionedPaymentFrozenEvent(payment.getId(), payment.getAmount()));
    verifyNoMoreInteractions(applicationEventPublisher);
  }

  private User givenAnOnboardedUser(String personalCode) {
    var user =
        User.builder()
            .id(123L)
            .personalCode(personalCode)
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    given(userRepository.findByPersonalCode(personalCode)).willReturn(Optional.of(user));
    given(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(PERSON, personalCode)))
        .willReturn(true);
    return user;
  }

  @Test
  void process_returnsPaymentWhenNoCodeAnywhere() {
    var payment = createPayment(null, "my money");

    service.process(payment);

    verify(sanctionAndPepScreener).nameScreeningOutcome("PÄRT ÕLEKÕRS");
    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "makse ei sisalda tuvastatavat isikukoodi/registrikoodi");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(),
                payment.getAmount(),
                "makse ei sisalda tuvastatavat isikukoodi/registrikoodi"));
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_sanctionedPayerOfAPaymentWithNoCodeAnywhere_isFrozenInsteadOfReturned() {
    var payment = createPayment(null, "my money").toBuilder().remitterName("IVAN IVANOV").build();
    given(sanctionAndPepScreener.nameScreeningOutcome("IVAN IVANOV")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.SANCTION_HIT);
    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_sanctionedPayerWithAnUnrecognisedIdCodeAndNoCodeInDescription_isFrozen() {
    var payment =
        createPayment("AB1234567", "my money").toBuilder().remitterName("IVAN IVANOV").build();
    given(sanctionAndPepScreener.nameScreeningOutcome("IVAN IVANOV")).willReturn(SANCTION_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.SANCTION_HIT);
    assertFrozenWithoutAnAccountInsteadOfReturned(payment);
  }

  @Test
  void process_payerScreeningUnavailableForAPaymentWithNoCodeAnywhere_paymentStaysReceived() {
    var payment = createPayment(null, "my money");
    given(sanctionAndPepScreener.nameScreeningOutcome("PÄRT ÕLEKÕRS")).willReturn(UNAVAILABLE);

    service.process(payment);

    verifyNoInteractions(savingFundPaymentRepository, savingsFundLedger, applicationEventPublisher);
  }

  @Test
  void process_politicallyExposedPayerOfAPaymentWithNoCodeAnywhere_isRecordedAndReturned() {
    var payment = createPayment(null, "my money");
    given(sanctionAndPepScreener.nameScreeningOutcome("PÄRT ÕLEKÕRS")).willReturn(PEP_HIT);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.PEP_HIT);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "makse ei sisalda tuvastatavat isikukoodi/registrikoodi");
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " "})
  void process_paymentWithNoCodeAnywhereAndNoPayerName_isReturnedUnscreened(String payerName) {
    var payment = createPayment(null, "my money").toBuilder().remitterName(payerName).build();

    service.process(payment);

    verifyNoInteractions(sanctionAndPepScreener);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "makse ei sisalda tuvastatavat isikukoodi/registrikoodi");
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_success_fallsBackToRemitterIdCodeWhenDescriptionLacksCode() {
    var payment = createPayment("37508295796", "my money");
    var user =
        User.builder()
            .id(123L)
            .personalCode("37508295796")
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    when(userRepository.findByPersonalCode("37508295796")).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, "37508295796")),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    var inOrder = inOrder(savingFundPaymentRepository);
    inOrder
        .verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    inOrder.verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_thirdPartyDeposit_isAttributedToTheUnitHolderNamedInTheDescription() {
    // A grandparent gifting into a grandchild's account: the remitter is neither the unit holder
    // nor their guardian, which bounced before the 18.09.2026 rules.
    var payment = createPayment("37508295796", "for user 61506150006");
    var unitHolder =
        User.builder()
            .id(456L)
            .personalCode("61506150006")
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    when(userRepository.findByPersonalCode("61506150006")).thenReturn(Optional.of(unitHolder));
    when(parentChildLinkService.hasRestrictedLegalCapacity(
            "61506150006", LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, "61506150006")),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), true);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(applicationEventPublisher, never()).publishEvent(any(UnattributedPaymentEvent.class));
  }

  @Test
  void process_thirdPartyDeposit_toAnAdultOfFullCapacity_stillBounces() {
    // The widening is only for unit holders who cannot act for themselves. A gift to an ordinary
    // adult is still returned, as it was before 18.09.2026.
    var payment = createPayment("37508295796", "for user 48806046007");
    var unitHolder =
        User.builder()
            .id(789L)
            .personalCode("48806046007")
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    when(userRepository.findByPersonalCode("48806046007")).thenReturn(Optional.of(unitHolder));
    when(parentChildLinkService.hasRestrictedLegalCapacity(
            "48806046007", LocalDate.of(2025, 10, 1)))
        .thenReturn(false);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "selgituses olev isikukood ei klapi maksja isikukoodiga");
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_companyPayingIntoAnotherCompanysAccount_isReturned() {
    var payment = createPayment("14118923", "company 10391131");

    service.process(payment);

    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void process_companyPayingIntoAnAdultsAccount_isReturned() {
    var payment = createPayment("12345678", "for user 48806046007");

    service.process(payment);

    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void process_companyPayingIntoAChildsAccount_isReturned() {
    var payment = createPayment("12345678", "61506150006, 1759300000, ABCDEF");
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void process_personPayingIntoACompanysAccount_isReturned() {
    var payment = createPayment("37508295796", "company 12345678");

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(
            payment.getId(), "selgituses olev registrikood ei klapi maksja registrikoodiga");
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_companyNamedRemitterWithoutIdCode_payingIntoAChildsAccount_isReturned() {
    var payment =
        createPayment(null, "61506150006, 1759300000, ABCDEF").toBuilder()
            .remitterName("Maasikas OÜ")
            .build();
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void process_companyNamedWithoutDiacriticsAndWithoutIdCode_payingIntoAChildsAccount_isReturned() {
    var payment =
        createPayment(null, "61506150006, 1759300000, ABCDEF").toBuilder()
            .remitterName("MAASIKAS OU")
            .build();
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void
      process_remitterWithoutIdCodeNamedOsauhingInUpperCase_payingIntoAnAdultsAccount_isReturned() {
    var payment =
        createPayment(null, "for user 48806046007").toBuilder()
            .remitterName("OSAÜHING MAASIKAS")
            .build();

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void process_remitterWithoutIdCodeNamedOuInLowerCase_payingIntoAnAdultsAccount_isReturned() {
    var payment =
        createPayment(null, "for user 48806046007").toBuilder().remitterName("maasikas oü").build();

    service.process(payment);

    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(payment);
  }

  @Test
  void
      process_personWithoutIdCodeWhoseNameMerelyContainsOuInsideAWord_payingIntoAChildsAccount_isAccepted() {
    var payment =
        createPayment(null, "61506150006, 1759300000, ABCDEF").toBuilder()
            .remitterName("PÄRT SOÜLA")
            .build();
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), null);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void
      process_remitterWithAPersonalCodeAndOuInTheName_payingIntoAChildsAccount_isAcceptedAsAPerson() {
    var payment =
        createPayment("37508295796", "61506150006, 1759300000, ABCDEF").toBuilder()
            .remitterName("ÕLEKÕRS OÜ")
            .build();
    givenAnOnboardedChild("61506150006");

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), true);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_companyNamedRemitterWithoutIdCode_payingIntoItsOwnAccount_isVerified() {
    var payment =
        createPayment(null, "company 12345678").toBuilder().remitterName("MAASIKAS OÜ").build();
    var company = Company.builder().registryCode("12345678").name("Maasikas OÜ").build();
    when(companyRepository.findByRegistryCode("12345678")).thenReturn(Optional.of(company));
    when(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "12345678")))
        .thenReturn(true);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(LEGAL_ENTITY, "12345678"), false);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  private void givenAnOnboardedChild(String personalCode) {
    var child =
        User.builder()
            .id(456L)
            .personalCode(personalCode)
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    when(userRepository.findByPersonalCode(personalCode)).thenReturn(Optional.of(child));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);
    when(parentChildLinkService.hasRestrictedLegalCapacity(personalCode, LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
  }

  private void assertReturnedBecauseACompanyCanOnlyPayIntoItsOwnAccount(SavingFundPayment payment) {
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "ettevõte saab teha sissemakseid ainult enda kontole");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(),
                payment.getAmount(),
                "ettevõte saab teha sissemakseid ainult enda kontole"));
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(savingsFundLedger, never()).recordPaymentReceived(any(), any(), any(), any());
  }

  @Test
  void process_noSuchUser() {
    var payment = createPayment("37508295796", "to user 37508295796");
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.empty());

    service.process(payment);

    verify(userRepository, atLeastOnce()).findByPersonalCode("37508295796");
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "isik ei ole Tuleva klient");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(), payment.getAmount(), "isik ei ole Tuleva klient"));
    verify(applicationEventPublisher, never()).publishEvent(any(SavingsPaymentFailedEvent.class));
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_notOnboarded() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user =
        User.builder().personalCode("37508295796").firstName("PÄRT").lastName("ÕLEKÕRS").build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(false);

    service.process(payment);

    verify(userRepository, atLeastOnce()).findByPersonalCode("37508295796");
    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "see isik ei ole täiendava kogumisfondiga liitunud");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(),
                payment.getAmount(),
                "see isik ei ole täiendava kogumisfondiga liitunud"));
    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(user) && e.getLocale().equals(Locale.of("et"))));
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_withoutRemitterIdCode_isAcceptedButWhoPaidStaysUnknown() {
    // Montonio often omits the remitter id code and foreign banks always do, so a gift from such
    // a bank used to bounce on the name check. It is accepted now — but a name that does not match
    // is not evidence of a third party (Wise sends its own name), so the verdict stays null.
    var payment = createPayment(null, "to user 61506150006");
    var unitHolder =
        User.builder()
            .id(444L)
            .personalCode("61506150006")
            .firstName("PEETER")
            .lastName("MEETER")
            .build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(unitHolder));
    when(parentChildLinkService.hasRestrictedLegalCapacity(
            "61506150006", LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "61506150006"), null);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verify(savingFundPaymentRepository)
        .recordPayerNameScreening(payment.getId(), PaymentAcceptance.Screening.CLEAR);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(applicationEventPublisher, never()).publishEvent(any(UnattributedPaymentEvent.class));
  }

  @Test
  void process_success() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user =
        User.builder()
            .id(123L)
            .personalCode("37508295796")
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, user.getPersonalCode())),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    var inOrder = inOrder(savingFundPaymentRepository);
    inOrder
        .verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    inOrder.verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_success_noRemitterIdCode() {
    var payment = createPayment(null, "to user 37508295796");
    var user =
        User.builder()
            .id(444L)
            .personalCode("37508295796")
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, user.getPersonalCode())),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_success_ignoreOtherValueInRemitterIdCode() {
    var payment = createPayment("P1234", "to user 37508295796");
    var user =
        User.builder()
            .id(444L)
            .personalCode("37508295796")
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, user.getPersonalCode())),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void
      process_success_remitterIdCodeWithLetterPrefix_notParsedAsEstonianRegistryCode_wiseScenario() {
    var payment =
        SavingFundPayment.builder()
            .id(randomUUID())
            .amount(new BigDecimal("100.00"))
            .remitterName("PÄRT ÕLEKÕRS")
            .remitterIban("BE72967148007616")
            .remitterIdCode("P13694547")
            .description("37508295796")
            .receivedBefore(Instant.parse("2025-10-01T20:59:59.999999Z"))
            .build();
    var user =
        User.builder()
            .id(444L)
            .personalCode("37508295796")
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, user.getPersonalCode())),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_success_allowNameMismatchIfRemitterIdCodeMatches() {
    var payment = createPayment("37508295796", "to user 37508295796");
    var user =
        User.builder()
            .id(123L)
            .personalCode("37508295796")
            .firstName("KEEGI")
            .lastName("TEINE")
            .build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);

    service.process(payment);

    verify(savingsFundOnboardingService).isOnboardingCompleted(new PartyId(PERSON, "37508295796"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, user.getPersonalCode())),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, "37508295796"), false);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void extractPartyIdFromDescription() {
    assertThat(service.extractPartyIdFromDescription(null)).isEmpty();
    assertThat(service.extractPartyIdFromDescription("")).isEmpty();
    assertThat(service.extractPartyIdFromDescription("abc")).isEmpty();
    assertThat(service.extractPartyIdFromDescription("abc123")).isEmpty();
    assertThat(service.extractPartyIdFromDescription("1234567890")).isEmpty();
    assertThat(service.extractPartyIdFromDescription("12345678901")).isEmpty();
    assertThat(service.extractPartyIdFromDescription("45009144745"))
        .contains(new PartyId(PERSON, "45009144745"));
    assertThat(service.extractPartyIdFromDescription("37508295796"))
        .contains(new PartyId(PERSON, "37508295796"));
    assertThat(service.extractPartyIdFromDescription("37508295795"))
        .withFailMessage("invalid personal code not accepted")
        .isEmpty();
    assertThat(service.extractPartyIdFromDescription("375082957961"))
        .withFailMessage("additional digits not accepted")
        .isEmpty();
    assertThat(service.extractPartyIdFromDescription("137508295796"))
        .withFailMessage("additional digits not accepted")
        .isEmpty();
    assertThat(service.extractPartyIdFromDescription("some prefix 37508295796"))
        .contains(new PartyId(PERSON, "37508295796"));
    assertThat(service.extractPartyIdFromDescription("some prefix,37508295796,some suffix"))
        .contains(new PartyId(PERSON, "37508295796"));
    assertThat(
            service.extractPartyIdFromDescription(
                "some prefix+37508295796/some suffix,45009144745"))
        .contains(new PartyId(PERSON, "37508295796"));
    assertThat(service.extractPartyIdFromDescription("12345678"))
        .contains(new PartyId(LEGAL_ENTITY, "12345678"));
    assertThat(service.extractPartyIdFromDescription("company 12345678"))
        .contains(new PartyId(LEGAL_ENTITY, "12345678"));
    assertThat(service.extractPartyIdFromDescription("1234567"))
        .withFailMessage("7 digits not a valid registry code")
        .isEmpty();
    assertThat(service.extractPartyIdFromDescription("123456789"))
        .withFailMessage("9 digits not a valid registry code")
        .isEmpty();
    assertThat(service.extractPartyIdFromDescription("38812121215, 1758182400, KQZM"))
        .withFailMessage("a gift link description still names its recipient")
        .contains(new PartyId(PERSON, "38812121215"));
    assertThat(service.extractPartyIdFromDescription("P13694547 makse 37508295796"))
        .withFailMessage(
            "11-digit personal code must take precedence over any 8-digit substring elsewhere")
        .contains(new PartyId(PERSON, "37508295796"));
  }

  @Test
  void parsePartyId() {
    assertThat(service.parsePartyId(null)).isEmpty();
    assertThat(service.parsePartyId("")).isEmpty();
    assertThat(service.parsePartyId("37508295796")).contains(new PartyId(PERSON, "37508295796"));
    assertThat(service.parsePartyId("12345678")).contains(new PartyId(LEGAL_ENTITY, "12345678"));
    assertThat(service.parsePartyId("P13694547"))
        .withFailMessage("Wise customer ID must not match as a registry code")
        .isEmpty();
    assertThat(service.parsePartyId("P11268897"))
        .withFailMessage("Wise customer ID must not match as a registry code")
        .isEmpty();
    assertThat(service.parsePartyId("some prefix 37508295796"))
        .withFailMessage("substring extraction must not apply to structured ID field")
        .isEmpty();
    assertThat(service.parsePartyId("37508295796 trailing"))
        .withFailMessage("substring extraction must not apply to structured ID field")
        .isEmpty();
    assertThat(service.parsePartyId("37508295795"))
        .withFailMessage("invalid personal code (bad checksum) must not be accepted")
        .isEmpty();
    assertThat(service.parsePartyId("1234567"))
        .withFailMessage("7 digits not a valid registry code")
        .isEmpty();
    assertThat(service.parsePartyId("123456789"))
        .withFailMessage("9 digits not a valid registry code")
        .isEmpty();
  }

  @Test
  void process_companyPayment_success() {
    var payment = createPayment("14118923", "company 14118923");
    var company = Company.builder().registryCode("14118923").name("Tuleva AS").build();
    when(companyRepository.findByRegistryCode("14118923")).thenReturn(Optional.of(company));
    when(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "14118923")))
        .thenReturn(true);

    service.process(payment);

    verify(companyRepository).findByRegistryCode("14118923");
    verify(savingsFundOnboardingService)
        .isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "14118923"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(LEGAL_ENTITY, "14118923")),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    var inOrder = inOrder(savingFundPaymentRepository);
    inOrder
        .verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(LEGAL_ENTITY, "14118923"), false);
    inOrder.verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_companyPayment_companyNotFound() {
    var payment = createPayment("12345678", "company 12345678");
    when(companyRepository.findByRegistryCode("12345678")).thenReturn(Optional.empty());

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "ettevõte ei ole Tuleva klient");
  }

  @Test
  void process_companyPayment_notOnboarded() {
    var payment = createPayment("12345678", "company 12345678");
    var company = Company.builder().registryCode("12345678").name("Tuleva AS").build();
    when(companyRepository.findByRegistryCode("12345678")).thenReturn(Optional.of(company));
    when(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "12345678")))
        .thenReturn(false);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "see ettevõte ei ole täiendava kogumisfondiga liitunud");
  }

  @Test
  void process_companyPayment_nameMismatch_noRemitterIdCode() {
    var payment = createPayment(null, "company 12345678");
    var company = Company.builder().registryCode("12345678").name("Tuleva AS").build();
    when(companyRepository.findByRegistryCode("12345678")).thenReturn(Optional.of(company));

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "maksja nimi ei klapi Tuleva andmetega");
  }

  @Test
  void
      process_success_companyPayment_remitterIdCodeWithLetterPrefix_notParsedAsEstonianRegistryCode() {
    var payment =
        SavingFundPayment.builder()
            .id(randomUUID())
            .amount(new BigDecimal("100.00"))
            .remitterName("Tuleva AS")
            .remitterIban("BE72967148007616")
            .remitterIdCode("P13694547")
            .description("14118923")
            .receivedBefore(Instant.parse("2025-10-01T20:59:59.999999Z"))
            .build();
    var company = Company.builder().registryCode("14118923").name("Tuleva AS").build();
    when(companyRepository.findByRegistryCode("14118923")).thenReturn(Optional.of(company));
    when(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "14118923")))
        .thenReturn(true);

    service.process(payment);

    verify(companyRepository).findByRegistryCode("14118923");
    verify(savingsFundOnboardingService)
        .isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "14118923"));
    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(LEGAL_ENTITY, "14118923")),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(LEGAL_ENTITY, "14118923"), false);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_companyPayment_success_nameMismatchAllowed_whenRemitterIdCodeMatches() {
    var payment = createPayment("14118923", "company 14118923");
    var company = Company.builder().registryCode("14118923").name("Tuleva AS").build();
    when(companyRepository.findByRegistryCode("14118923")).thenReturn(Optional.of(company));
    when(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(LEGAL_ENTITY, "14118923")))
        .thenReturn(true);

    service.process(payment);

    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(LEGAL_ENTITY, "14118923")),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(LEGAL_ENTITY, "14118923"), false);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
  }

  @Test
  void
      identityCheckFailure_publishesSavingsPaymentFailedEvent_whenNoRemitterIdCodeAndPaymentHasParty() {
    var user =
        User.builder()
            .id(123L)
            .personalCode("37508295796")
            .firstName("PÄRT")
            .lastName("ÕLEKÕRS")
            .build();
    var payment =
        SavingFundPayment.builder()
            .id(randomUUID())
            .amount(new BigDecimal("100.00"))
            .partyId(new PartyId(PERSON, user.getPersonalCode()))
            .remitterName("PÄRT ÕLEKÕRS")
            .remitterIban("EE123456789012345678")
            .description("no personal code here")
            .receivedBefore(Instant.parse("2025-10-01T20:59:59.999999Z"))
            .build();

    when(userRepository.findByPersonalCode(user.getPersonalCode())).thenReturn(Optional.of(user));

    service.process(payment);

    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(user) && e.getLocale().equals(Locale.of("et"))));
  }

  @Test
  void identityCheckFailure_publishesSavingsPaymentFailedEventForRemitter_whenChildPartyAttached() {
    var parentCode = "38812121215";
    var childCode = "61506150006";
    var parent =
        User.builder()
            .id(123L)
            .personalCode(parentCode)
            .firstName("JAAN")
            .lastName("MAASIKAS")
            .build();
    var child =
        User.builder()
            .id(456L)
            .personalCode(childCode)
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    var payment =
        SavingFundPayment.builder()
            .id(randomUUID())
            .amount(new BigDecimal("100.00"))
            .partyId(new PartyId(PERSON, childCode))
            .remitterName("JAAN MAASIKAS")
            .remitterIban("EE123456789012345678")
            .remitterIdCode(parentCode)
            .description("for child " + childCode)
            .receivedBefore(Instant.parse("2025-10-01T20:59:59.999999Z"))
            .build();
    when(userRepository.findByPersonalCode(parentCode)).thenReturn(Optional.of(parent));
    when(userRepository.findByPersonalCode(childCode)).thenReturn(Optional.of(child));
    when(parentChildLinkService.hasRestrictedLegalCapacity(childCode, LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
    when(parentChildLinkService.isGuardian(parentCode, childCode)).thenReturn(false);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "see isik ei ole täiendava kogumisfondiga liitunud");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(),
                payment.getAmount(),
                "see isik ei ole täiendava kogumisfondiga liitunud"));
    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(parent)
                        && e.getLocale().equals(Locale.of("et"))
                        && e.getRecipient().equals(new PartyId(PERSON, childCode))));
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void identityCheckFailure_namesTheChildInTheDescriptionEvenThoughNoPartyIsAttachedYet() {
    var parentCode = "38812121215";
    var childCode = "61506150006";
    var parent = User.builder().id(123L).personalCode(parentCode).firstName("JAAN").build();
    var child = User.builder().id(456L).personalCode(childCode).firstName("MARI").build();
    var payment = createPayment(parentCode, "for child " + childCode);
    given(userRepository.findByPersonalCode(parentCode)).willReturn(Optional.of(parent));
    given(userRepository.findByPersonalCode(childCode)).willReturn(Optional.of(child));
    given(parentChildLinkService.hasRestrictedLegalCapacity(childCode, LocalDate.of(2025, 10, 1)))
        .willReturn(true);

    service.process(payment);

    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(parent)
                        && e.getRecipient().equals(new PartyId(PERSON, childCode))));
  }

  @Test
  void identityCheckFailure_namesTheCompanyInTheDescriptionWhenPaidFromAPersonalAccount() {
    var boardMemberCode = "38812121215";
    var registryCode = "12345678";
    var boardMember =
        User.builder().id(123L).personalCode(boardMemberCode).firstName("JAAN").build();
    var payment = createPayment(boardMemberCode, "for company " + registryCode);
    given(userRepository.findByPersonalCode(boardMemberCode)).willReturn(Optional.of(boardMember));

    service.process(payment);

    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(boardMember)
                        && e.getRecipient().equals(new PartyId(LEGAL_ENTITY, registryCode))));
  }

  @Test
  void identityCheckFailure_namesTheCompanyForAnAppPaymentMadeFromAPersonalAccount() {
    var boardMemberCode = "38812121215";
    var company = new PartyId(LEGAL_ENTITY, "12345678");
    var boardMember =
        User.builder().id(123L).personalCode(boardMemberCode).firstName("JAAN").build();
    var payment =
        createPayment(boardMemberCode, company.code() + ", 1761900000").toBuilder()
            .partyId(company)
            .build();
    given(userRepository.findByPersonalCode(boardMemberCode)).willReturn(Optional.of(boardMember));

    service.process(payment);

    verify(savingFundPaymentRepository)
        .addReturnReason(
            payment.getId(), "selgituses olev registrikood ei klapi maksja registrikoodiga");
    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(boardMember) && e.getRecipient().equals(company)));
  }

  @Test
  void identityCheckFailure_publishesNoFailedEventWhenACompanysOwnAccountPaidWithoutAnIdCode() {
    var company = new PartyId(LEGAL_ENTITY, "12345678");
    var payment =
        createPayment(null, company.code() + ", 1761900000").toBuilder().partyId(company).build();

    service.process(payment);

    verify(applicationEventPublisher, never()).publishEvent(any(SavingsPaymentFailedEvent.class));
  }

  @Test
  void identityCheckFailure_namesThePayersOwnAccountWhenThePaymentNamesNoAccount() {
    var user = User.builder().id(123L).personalCode("37508295796").firstName("PÄRT").build();
    var payment =
        createPayment(null, "no personal code here").toBuilder()
            .partyId(new PartyId(PERSON, user.getPersonalCode()))
            .build();
    given(userRepository.findByPersonalCode(user.getPersonalCode())).willReturn(Optional.of(user));

    service.process(payment);

    verify(applicationEventPublisher)
        .publishEvent(
            argThat(
                (SavingsPaymentFailedEvent e) ->
                    e.getUser().equals(user)
                        && e.getRecipient().equals(new PartyId(PERSON, user.getPersonalCode()))));
  }

  @Test
  void
      identityCheckFailure_publishesNoSavingsPaymentFailedEvent_whenRemitterIsNotAUserAndChildPartyAttached() {
    var remitterCode = "38812121215";
    var childCode = "61506150006";
    var child =
        User.builder()
            .id(456L)
            .personalCode(childCode)
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    var payment =
        SavingFundPayment.builder()
            .id(randomUUID())
            .amount(new BigDecimal("100.00"))
            .partyId(new PartyId(PERSON, childCode))
            .remitterName("JAAN MAASIKAS")
            .remitterIban("EE123456789012345678")
            .remitterIdCode(remitterCode)
            .description("for child " + childCode)
            .receivedBefore(Instant.parse("2025-10-01T20:59:59.999999Z"))
            .build();
    when(userRepository.findByPersonalCode(remitterCode)).thenReturn(Optional.empty());
    when(userRepository.findByPersonalCode(childCode)).thenReturn(Optional.of(child));
    when(parentChildLinkService.hasRestrictedLegalCapacity(childCode, LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
    when(parentChildLinkService.isGuardian(remitterCode, childCode)).thenReturn(false);

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "see isik ei ole täiendava kogumisfondiga liitunud");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(),
                payment.getAmount(),
                "see isik ei ole täiendava kogumisfondiga liitunud"));
    verify(applicationEventPublisher, never()).publishEvent(any(SavingsPaymentFailedEvent.class));
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void identityCheckFailure_publishesNoSavingsPaymentFailedEvent_whenRemitterIsNotAUser() {
    var remitterCode = "38812121215";
    var payment = createPayment(remitterCode, "no code here");
    when(userRepository.findByPersonalCode(remitterCode)).thenReturn(Optional.empty());

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "isik ei ole Tuleva klient");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
    verify(applicationEventPublisher)
        .publishEvent(
            new UnattributedPaymentEvent(
                payment.getId(), payment.getAmount(), "isik ei ole Tuleva klient"));
    verify(applicationEventPublisher, never()).publishEvent(any(SavingsPaymentFailedEvent.class));
    verifyNoMoreInteractions(savingFundPaymentRepository);
  }

  @Test
  void process_parentRepresentingChild_validLink_paymentVerifiedForChild() {
    var parentCode = "38812121215";
    var childCode = "61506150006";
    var payment = createPayment(parentCode, "for child " + childCode);
    var child =
        User.builder()
            .id(456L)
            .personalCode(childCode)
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    when(userRepository.findByPersonalCode(childCode)).thenReturn(Optional.of(child));
    when(parentChildLinkService.hasRestrictedLegalCapacity(childCode, LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
    when(savingsFundOnboardingService.isOnboardingCompleted(new PartyId(PERSON, childCode)))
        .thenReturn(true);
    when(parentChildLinkService.isGuardian(parentCode, childCode)).thenReturn(true);

    service.process(payment);

    verify(savingsFundLedger)
        .recordPaymentReceived(
            LedgerRefs.from(new PartyId(PERSON, childCode)),
            payment.getAmount(),
            payment.getId(),
            LocalDate.of(2025, 10, 1));
    var inOrder = inOrder(savingFundPaymentRepository);
    inOrder
        .verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, childCode), true);
    inOrder.verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    verify(applicationEventPublisher)
        .publishEvent(
            new TrackableSystemEvent(
                TrackableEventType.MINOR_DEPOSIT_VERIFIED,
                Map.of(
                    "parentPersonalCode",
                    parentCode,
                    "childPersonalCode",
                    childCode,
                    "paymentId",
                    payment.getId(),
                    "amount",
                    payment.getAmount())));
    verify(parentChildLinkService, never()).isActiveRepresentation(any(), any());
  }

  @Test
  void process_depositForChild_noValidLink_isAcceptedButNotCountedAsAGuardianDeposit() {
    var remitterCode = "38812121215";
    var childCode = "61506150006";
    var payment = createPayment(remitterCode, "for child " + childCode);
    var child =
        User.builder()
            .id(456L)
            .personalCode(childCode)
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build();
    when(userRepository.findByPersonalCode(childCode)).thenReturn(Optional.of(child));
    when(parentChildLinkService.hasRestrictedLegalCapacity(childCode, LocalDate.of(2025, 10, 1)))
        .thenReturn(true);
    when(savingsFundOnboardingService.isOnboardingCompleted(any(PartyId.class))).thenReturn(true);
    when(parentChildLinkService.isGuardian(remitterCode, childCode)).thenReturn(false);

    service.process(payment);

    verify(savingFundPaymentRepository)
        .attachParty(payment.getId(), new PartyId(PERSON, childCode), true);
    verify(savingFundPaymentRepository).changeStatus(payment.getId(), VERIFIED);
    verifyNoMoreInteractions(savingFundPaymentRepository);
    // MINOR_DEPOSIT_VERIFIED stays reserved for a guardian funding the child they represent.
    verify(applicationEventPublisher, never()).publishEvent(any(TrackableSystemEvent.class));
  }

  private SavingFundPayment createPayment(String remitterIdCode, String description) {
    return SavingFundPayment.builder()
        .id(randomUUID())
        .amount(new BigDecimal("100.00"))
        .remitterName("PÄRT ÕLEKÕRS")
        .remitterIban("EE123456789012345678")
        .remitterIdCode(remitterIdCode)
        .description(description)
        .receivedBefore(Instant.parse("2025-10-01T20:59:59.999999Z"))
        .build();
  }

  @Test
  void process_userWithoutRemitterNameOrIdCode_isReturnedAsNameMismatch() {
    var payment = createPayment(null, "to user 37508295796").toBuilder().remitterName(null).build();
    var user = User.builder().firstName("PEETER").lastName("MEETER").build();
    when(userRepository.findByPersonalCode(any())).thenReturn(Optional.of(user));

    service.process(payment);

    verify(savingFundPaymentRepository).changeStatus(payment.getId(), TO_BE_RETURNED);
    verify(savingFundPaymentRepository)
        .addReturnReason(payment.getId(), "maksja nimi ei klapi Tuleva andmetega");
    verify(savingsFundLedger)
        .recordUnattributedPayment(payment.getAmount(), payment.getId(), LocalDate.of(2025, 10, 1));
  }
}
