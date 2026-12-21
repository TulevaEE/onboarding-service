package ee.tuleva.onboarding.kyb;

import static ee.tuleva.onboarding.aml.AmlCheckType.*;
import static ee.tuleva.onboarding.kyb.CompanyStatus.R;
import static ee.tuleva.onboarding.kyb.KybScreeningTrigger.RESCREENING;
import static ee.tuleva.onboarding.kyb.KybScreeningTrigger.SUBMISSION;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.boardMemberOnly;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.boardMemberOwner;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.companyWith;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.kybPerson;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.shareholderOwner;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.totalOwnershipOf;
import static ee.tuleva.onboarding.party.PartyId.Type.LEGAL_ENTITY;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.COMPLETED;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.REJECTED;
import static ee.tuleva.onboarding.time.ClockHolder.aYearAgo;
import static java.time.temporal.ChronoUnit.DAYS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ee.tuleva.onboarding.aml.AmlCheck;
import ee.tuleva.onboarding.aml.AmlCheckRepository;
import ee.tuleva.onboarding.aml.AmlCheckType;
import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.ariregister.AnnualReport;
import ee.tuleva.onboarding.ariregister.FinancialYear;
import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.savings.fund.SavingsFundOnboardingRepository;
import ee.tuleva.onboarding.time.ClockHolder;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@SharedIntegrationContext
@MockitoBean(types = PepAndSanctionCheckService.class)
@Transactional
class KybScreeningIntegrationTest {

  private static final PersonalCode PERSONAL_CODE = new PersonalCode("38501010002");
  private static final Instant NOW = Instant.parse("2025-06-01T00:00:00Z");
  private static final Map<String, Object> COMPANY_PARTIES_METADATA_CHANGED =
      Map.of(
          "check",
          "COMPANY_PARTIES",
          "previousSuccess",
          true,
          "currentSuccess",
          true,
          "metadataChanged",
          true);

  @Autowired private KybScreeningService kybScreeningService;
  @Autowired private AmlCheckRepository amlCheckRepository;

  @Autowired private SavingsFundOnboardingRepository onboardingRepository;
  @Autowired private JsonMapper objectMapper;
  @Autowired private Clock clock;
  @Autowired private EntityManager entityManager;
  @Autowired private PepAndSanctionCheckService sanctionCheckService;

  @BeforeEach
  void setUp() {
    when(sanctionCheckService.matchCompany(any()))
        .thenReturn(
            new MatchResponse(
                objectMapper.createArrayNode(), objectMapper.createObjectNode(), Set.of()));
  }

  @AfterEach
  void resetClock() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void singlePersonCompanyWithValidOwnershipAndCompletedKycCreatesSuccessfulChecks() {
    var person = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    var data = companyWith(person);

    var results = kybScreeningService.screen(data, SUBMISSION);

    assertThat(results).hasSize(14).allMatch(KybCheck::success);

    var amlChecks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(
            PERSONAL_CODE.value(), aYearAgo());
    var types = amlChecks.stream().map(AmlCheck::getType).toList();
    assertThat(types)
        .containsExactlyInAnyOrder(
            KYB_COMPANY_STRUCTURE,
            KYB_COMPANY_ACTIVE,
            KYB_SOLE_MEMBER_OWNERSHIP,
            KYB_RELATED_PERSONS_KYC,
            KYB_COMPANY_SANCTION,
            KYB_COMPANY_PEP,
            KYB_HIGH_RISK_NACE,
            KYB_COMPANY_LEGAL_FORM,
            KYB_COMPANY_REGISTERED_IN_ESTONIA,
            KYB_SELF_CERTIFICATION,
            KYB_COMPANY_PARTIES,
            KYB_OWNERSHIP_HISTORY,
            KYB_ANNUAL_REPORTS,
            KYB_DATA_CHANGED);
    assertThat(amlChecks).allMatch(AmlCheck::isSuccess);
  }

  @Test
  void singlePersonCompanyWithInvalidOwnershipCreatesFailedCheck() {
    var person =
        kybPerson()
            .personalCode(PERSONAL_CODE)
            .boardMember(true)
            .shareholder(true)
            .ownershipPercent(BigDecimal.valueOf(100))
            .kycStatus(KybKycStatus.COMPLETED)
            .build();
    var data = companyWith(person);

    var results = kybScreeningService.screen(data, SUBMISSION);

    assertThat(results).filteredOn(c -> !c.success()).hasSize(1);

    var amlChecks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(
            PERSONAL_CODE.value(), aYearAgo());
    var failedCheck =
        amlChecks.stream().filter(c -> c.getType() == KYB_SOLE_MEMBER_OWNERSHIP).findFirst();
    assertThat(failedCheck).isPresent();
    assertThat(failedCheck.get().isSuccess()).isFalse();
  }

  @Test
  @SuppressWarnings("unchecked")
  void dataChangedCheckDetectsChangesOnRerun() {
    var person = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    var data = companyWith(person);

    kybScreeningService.screen(data, SUBMISSION);

    var changedData =
        new KybCompanyData(
            new CompanyDto(new RegistryCode("12345678"), "Test OÜ", List.of("62011"), LegalForm.OÜ),
            PERSONAL_CODE,
            CompanyStatus.L,
            List.of(person),
            totalOwnershipOf(List.of(person)),
            new SelfCertification(true, true, true),
            "EE",
            "Harju maakond, Tallinn, Pärnu mnt 1",
            null,
            List.of(),
            new RegisterHistory(List.of(), List.of(), List.of()));

    var secondResults = kybScreeningService.screen(changedData, RESCREENING);

    var dataChangedCheck =
        secondResults.stream().filter(c -> c.type() == KybCheckType.DATA_CHANGED).findFirst();
    assertThat(dataChangedCheck).isPresent();
    assertThat(dataChangedCheck.get().success()).isFalse();

    var changes = (List<Map<String, Object>>) dataChangedCheck.get().metadata().get("changes");
    assertThat(changes).isNotEmpty();
    assertThat(changes).anyMatch(c -> "COMPANY_ACTIVE".equals(c.get("check")));
  }

  @Test
  void relatedPersonWithRejectedKycCreatesFailedKycCheck() {
    var person = boardMemberOwner(PERSONAL_CODE, 100.0).kycStatus(KybKycStatus.REJECTED).build();
    var data = companyWith(person);

    var results = kybScreeningService.screen(data, SUBMISSION);

    var kycCheck =
        results.stream().filter(c -> c.type() == KybCheckType.RELATED_PERSONS_KYC).findFirst();
    assertThat(kycCheck).isPresent();
    assertThat(kycCheck.get().success()).isFalse();

    var amlChecks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(
            PERSONAL_CODE.value(), aYearAgo());
    var kycAmlCheck =
        amlChecks.stream().filter(c -> c.getType() == KYB_RELATED_PERSONS_KYC).findFirst();
    assertThat(kycAmlCheck).isPresent();
    assertThat(kycAmlCheck.get().isSuccess()).isFalse();
  }

  @Test
  void companyWithUnidentifiedRelatedPersonIsBlockedWithoutCrashing() {
    var unidentified =
        boardMemberOwner((PersonalCode) null, 100.0).kycStatus(KybKycStatus.UNKNOWN).build();
    var data = companyWith(unidentified);

    var results = kybScreeningService.screen(data, SUBMISSION);

    var structureCheck =
        results.stream().filter(c -> c.type() == KybCheckType.COMPANY_STRUCTURE).findFirst();
    assertThat(structureCheck).isPresent();
    assertThat(structureCheck.get().success()).isFalse();

    var kycCheck =
        results.stream().filter(c -> c.type() == KybCheckType.RELATED_PERSONS_KYC).findFirst();
    assertThat(kycCheck).isPresent();
    assertThat(kycCheck.get().success()).isFalse();

    var amlChecks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(
            PERSONAL_CODE.value(), aYearAgo());
    var structureAmlCheck =
        amlChecks.stream().filter(c -> c.getType() == KYB_COMPANY_STRUCTURE).findFirst();
    assertThat(structureAmlCheck).isPresent();
    assertThat(structureAmlCheck.get().isSuccess()).isFalse();
  }

  @Test
  @SuppressWarnings("unchecked")
  void rescreeningAnUnchangedSoleOwnerCompanyDoesNotFlagDataChanged() {
    // Same company, screened twice with byte-identical input. The ownership and age metadata must
    // survive the AmlCheck jsonb round-trip so KybDataChangeDetector sees no change. AML #78: a
    // BigDecimal ownershipPercent was reloaded as a Double, so DATA_CHANGED fired for ~95% of
    // companies on every screening.
    var person = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    var data =
        new KybCompanyData(
            new CompanyDto(new RegistryCode("12345678"), "Test OÜ", List.of("62011"), LegalForm.OÜ),
            PERSONAL_CODE,
            R,
            List.of(person),
            totalOwnershipOf(List.of(person)),
            new SelfCertification(true, true, true),
            "EE",
            "Harju maakond, Tallinn, Pärnu mnt 1",
            LocalDate.now(clock).minusYears(3),
            List.of(),
            new RegisterHistory(List.of(), List.of(), List.of()));

    kybScreeningService.screen(data, SUBMISSION);
    // Force a fresh read so the second screening deserializes metadata from JSON, exactly as a
    // separate production screening transaction does — not the in-transaction L1 cache.
    entityManager.flush();
    entityManager.clear();
    var secondResults = kybScreeningService.screen(data, RESCREENING);

    var dataChanged =
        secondResults.stream()
            .filter(c -> c.type() == KybCheckType.DATA_CHANGED)
            .findFirst()
            .orElseThrow();
    assertThat(dataChanged.success()).isTrue();
    assertThat((List<Map<String, Object>>) dataChanged.metadata().get("changes")).isEmpty();
  }

  @Test
  void missingBeneficialOwnerEvidenceKeepsCompletedCompanyCompleted() {
    var registryCode = "12345678";
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    kybScreeningService.screen(companyWith(owner), SUBMISSION);
    assertThat(onboardingRepository.findStatus(registryCode, LEGAL_ENTITY)).contains(COMPLETED);

    entityManager.flush();
    entityManager.clear();

    var ownerWithoutBeneficialOwnerEvidence =
        boardMemberOwner(PERSONAL_CODE, 100.0).beneficialOwner(false).build();
    var results =
        kybScreeningService.screen(companyWith(ownerWithoutBeneficialOwnerEvidence), RESCREENING);

    assertThat(results)
        .anyMatch(check -> check.type() == KybCheckType.SOLE_MEMBER_OWNERSHIP && !check.success());
    assertThat(onboardingRepository.findStatus(registryCode, LEGAL_ENTITY)).contains(COMPLETED);
  }

  @Test
  void aCompletedCompanyIsNotRejectedJustBecauseItsOwnershipCheckStartsRecordingTheTotal() {
    var registryCode = "12345678";
    var boardMember = boardMemberOwner(PERSONAL_CODE, 50.0).build();
    var otherOwner = shareholderOwner("40404049996", 50.0).build();
    kybScreeningService.screen(companyWith(boardMember, otherOwner), SUBMISSION);
    assertThat(onboardingRepository.findStatus(registryCode, LEGAL_ENTITY)).contains(COMPLETED);
    entityManager.flush();
    recordedWithoutTheTotal(KYB_SINGLE_BOARD_MEMBER_OWNERSHIP);
    entityManager.flush();
    entityManager.clear();

    var results =
        kybScreeningService.screen(
            companyWith(
                boardMemberOwner(PERSONAL_CODE, 50.0).beneficialOwner(false).build(),
                shareholderOwner("40404049996", 50.0).beneficialOwner(false).build()),
            RESCREENING);

    assertThat(results)
        .anyMatch(
            check ->
                check.type() == KybCheckType.SINGLE_BOARD_MEMBER_OWNERSHIP && !check.success());
    assertThat(onboardingRepository.findStatus(registryCode, LEGAL_ENTITY)).contains(COMPLETED);
  }

  private void recordedWithoutTheTotal(AmlCheckType type) {
    amlCheckRepository.findAll().stream()
        .filter(check -> check.getType() == type)
        .forEach(
            check -> {
              var metadata = new HashMap<>(check.getMetadata());
              metadata.remove("totalOwnership");
              check.setMetadata(metadata);
              amlCheckRepository.save(check);
            });
  }

  @Test
  void ownerChangeStillRejectsCompletedCompany() {
    var registryCode = "12345678";
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    kybScreeningService.screen(companyWith(owner), SUBMISSION);

    entityManager.flush();
    entityManager.clear();

    var newOwnerWithoutBeneficialOwnerEvidence =
        boardMemberOwner("49001010001", 100.0).beneficialOwner(false).build();
    kybScreeningService.screen(companyWith(newOwnerWithoutBeneficialOwnerEvidence), RESCREENING);

    assertThat(onboardingRepository.findStatus(registryCode, LEGAL_ENTITY)).contains(REJECTED);
  }

  @Test
  @SuppressWarnings("unchecked")
  void rescreeningAnUnchangedDualOwnerCompanyDoesNotFlagDataChanged() {
    var person1 = boardMemberOwner(PERSONAL_CODE, 50.0).build();
    var person2 = boardMemberOwner("49001010001", 50.0).build();
    var data =
        new KybCompanyData(
            new CompanyDto(new RegistryCode("12345678"), "Test OÜ", List.of("62011"), LegalForm.OÜ),
            PERSONAL_CODE,
            R,
            List.of(person1, person2),
            totalOwnershipOf(List.of(person1, person2)),
            new SelfCertification(true, true, true),
            "EE",
            "Harju maakond, Tallinn, Pärnu mnt 1",
            LocalDate.now(clock).minusYears(3),
            List.of(),
            new RegisterHistory(List.of(), List.of(), List.of()));

    kybScreeningService.screen(data, SUBMISSION);
    // Force a fresh read so the second screening deserializes metadata from JSON, exactly as a
    // separate production screening transaction does — not the in-transaction L1 cache.
    entityManager.flush();
    entityManager.clear();
    var secondResults = kybScreeningService.screen(data, RESCREENING);

    var dataChanged =
        secondResults.stream()
            .filter(c -> c.type() == KybCheckType.DATA_CHANGED)
            .findFirst()
            .orElseThrow();
    assertThat(dataChanged.success()).isTrue();
    assertThat((List<Map<String, Object>>) dataChanged.metadata().get("changes")).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void rescreeningAfterAGenuineOwnerChangeStillFlagsDataChanged() {
    var firstOwner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    kybScreeningService.screen(companyWith(firstOwner), SUBMISSION);
    entityManager.flush();
    entityManager.clear();

    // Genuine change: a different natural person now solely owns the company.
    var newOwner = boardMemberOwner("49001010001", 100.0).build();
    var secondResults = kybScreeningService.screen(companyWith(newOwner), RESCREENING);

    var dataChanged =
        secondResults.stream()
            .filter(c -> c.type() == KybCheckType.DATA_CHANGED)
            .findFirst()
            .orElseThrow();
    assertThat(dataChanged.success()).isFalse();
    var changes = (List<Map<String, Object>>) dataChanged.metadata().get("changes");
    assertThat(changes).anyMatch(c -> "SOLE_MEMBER_OWNERSHIP".equals(c.get("check")));
  }

  @Test
  void companyFoundedLessThanAYearAgoCreatesFailingCompanyAgeCheck() {
    var person = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    var data =
        new KybCompanyData(
            new CompanyDto(new RegistryCode("12345678"), "Test OÜ", List.of("62011"), LegalForm.OÜ),
            PERSONAL_CODE,
            R,
            List.of(person),
            totalOwnershipOf(List.of(person)),
            new SelfCertification(true, true, true),
            "EE",
            "Harju maakond, Tallinn, Pärnu mnt 1",
            LocalDate.now(clock).minusMonths(1),
            List.of(),
            new RegisterHistory(List.of(), List.of(), List.of()));

    kybScreeningService.screen(data, SUBMISSION);

    var amlChecks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(
            PERSONAL_CODE.value(), aYearAgo());
    var ageCheck = amlChecks.stream().filter(c -> c.getType() == KYB_COMPANY_AGE).findFirst();
    assertThat(ageCheck).as("KYB_COMPANY_AGE AmlCheck should be persisted").isPresent();
    assertThat(ageCheck.get().isSuccess()).isFalse();
  }

  @Test
  @SuppressWarnings("unchecked")
  void rescreeningACompanyIgnoresAnotherCompanyOfTheSameRepresentative() {
    // AML #78: KybDataChangeDetector read history by personal_code only, so a representative tied
    // to
    // two companies had each company's checks compared against the other company's most recent row.
    // Identical nightly re-screenings then flagged DATA_CHANGED for every such company. History is
    // now scoped to the company, so another company of the same representative is ignored. The
    // clock
    // is advanced between screenings so the other company's row is unambiguously the most recent.
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();

    ClockHolder.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
    kybScreeningService.screen(companyFor("11111111", "62011", owner), SUBMISSION);
    entityManager.flush();
    entityManager.clear();

    ClockHolder.setClock(Clock.fixed(NOW.plus(1, DAYS), ZoneOffset.UTC));
    kybScreeningService.screen(companyFor("22222222", "41201", owner), SUBMISSION);
    entityManager.flush();
    entityManager.clear();

    ClockHolder.setClock(Clock.fixed(NOW.plus(2, DAYS), ZoneOffset.UTC));
    var rescreenFirstCompany =
        kybScreeningService.screen(companyFor("11111111", "62011", owner), RESCREENING);

    var dataChanged =
        rescreenFirstCompany.stream()
            .filter(c -> c.type() == KybCheckType.DATA_CHANGED)
            .findFirst()
            .orElseThrow();
    assertThat(dataChanged.success()).isTrue();
    assertThat((List<Map<String, Object>>) dataChanged.metadata().get("changes")).isEmpty();
  }

  @Test
  void rescreeningUnchangedPartiesRecordsThemAndFlagsNoCompanyPartiesChange() {
    var boardMemberOwner = boardMemberOwner(PERSONAL_CODE, 60.0).build();
    var legalEntityShareholder =
        shareholderOwner("18888888", 40.0).naturalPerson(false).beneficialOwner(false).build();
    var unidentifiedBoardMember =
        kybPerson().boardMember(true).kycStatus(KybKycStatus.COMPLETED).build();
    var data = companyWith(boardMemberOwner, legalEntityShareholder, unidentifiedBoardMember);

    screenOnDay(0, data, SUBMISSION);
    var dataChanged = dataChangedOf(screenOnDay(1, data, RESCREENING));

    assertThat(dataChanged.success()).isTrue();
    assertThat(changesOf(dataChanged)).isEmpty();
    assertThat(latestCompanyPartiesMetadata())
        .isEqualTo(
            Map.of(
                "parties",
                List.of(
                    Map.of(
                        "code",
                        "18888888",
                        "naturalPerson",
                        false,
                        "roles",
                        List.of("SHAREHOLDER")),
                    Map.of(
                        "code",
                        PERSONAL_CODE.value(),
                        "naturalPerson",
                        true,
                        "roles",
                        List.of("BOARD_MEMBER", "SHAREHOLDER", "BENEFICIAL_OWNER")),
                    Map.of("naturalPerson", true, "roles", List.of("BOARD_MEMBER")))));
  }

  @Test
  void replacingABoardMemberFlagsCompanyPartiesChangedUntilTheNewBoardIsRescreened() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    var newBoard = companyWith(owner, boardMemberOnly("48888888888").build());
    screenOnDay(0, companyWith(owner, boardMemberOnly("38888888888").build()), SUBMISSION);

    var afterReplacement = dataChangedOf(screenOnDay(1, newBoard, RESCREENING));
    var afterRescreening = dataChangedOf(screenOnDay(2, newBoard, RESCREENING));

    assertThat(afterReplacement.success()).isFalse();
    assertThat(changesOf(afterReplacement)).containsExactly(COMPANY_PARTIES_METADATA_CHANGED);
    assertThat(afterRescreening.success()).isTrue();
    assertThat(changesOf(afterRescreening)).isEmpty();
  }

  @Test
  void aPartyLeavingWithoutAReplacementFlagsCompanyPartiesChanged() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    screenOnDay(0, companyWith(owner, boardMemberOnly("38888888888").build()), SUBMISSION);

    var dataChanged = dataChangedOf(screenOnDay(1, companyWith(owner), RESCREENING));

    assertThat(changesOf(dataChanged))
        .containsExactlyInAnyOrder(
            COMPANY_PARTIES_METADATA_CHANGED,
            Map.of(
                "check",
                "COMPANY_STRUCTURE",
                "previousSuccess",
                true,
                "currentSuccess",
                true,
                "metadataChanged",
                true),
            Map.of(
                "check",
                "DUAL_MEMBER_OWNERSHIP",
                "previousSuccess",
                true,
                "currentSuccess",
                "N/A",
                "metadataChanged",
                true));
  }

  @Test
  void aPartyGainingTheBeneficialOwnerRoleFlagsCompanyPartiesChanged() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    screenOnDay(0, companyWith(owner, boardMemberOnly("38888888888").build()), SUBMISSION);

    var dataChanged =
        dataChangedOf(
            screenOnDay(
                1,
                companyWith(owner, boardMemberOnly("38888888888").beneficialOwner(true).build()),
                RESCREENING));

    assertThat(changesOf(dataChanged)).containsExactly(COMPANY_PARTIES_METADATA_CHANGED);
  }

  @Test
  void aPartyLosingTheBeneficialOwnerRoleFlagsCompanyPartiesChanged() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    screenOnDay(
        0,
        companyWith(owner, boardMemberOnly("38888888888").beneficialOwner(true).build()),
        SUBMISSION);

    var dataChanged =
        dataChangedOf(
            screenOnDay(
                1, companyWith(owner, boardMemberOnly("38888888888").build()), RESCREENING));

    assertThat(changesOf(dataChanged)).containsExactly(COMPANY_PARTIES_METADATA_CHANGED);
  }

  @Test
  void aChangedBoardAfterAScreeningWithoutCompanyPartiesFlagsNoCompanyPartiesChange() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    screenOnDay(0, companyWith(owner, boardMemberOnly("38888888888").build()), SUBMISSION);
    amlCheckRepository.findAll().stream()
        .filter(check -> check.getType() == KYB_COMPANY_PARTIES)
        .forEach(amlCheckRepository::delete);

    var dataChanged =
        dataChangedOf(
            screenOnDay(
                1, companyWith(owner, boardMemberOnly("48888888888").build()), RESCREENING));

    assertThat(dataChanged.success()).isTrue();
    assertThat(changesOf(dataChanged)).isEmpty();
  }

  @Test
  void anUnchangedRegisterHistoryReadsBackEqualAndFlagsNoChange() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    var data = companyWithHistory(owner, history(List.of(REPORT_2024)));
    screenOnDay(0, data, SUBMISSION);

    var dataChanged = dataChangedOf(screenOnDay(1, data, RESCREENING));

    assertThat(dataChanged.success()).isTrue();
    assertThat(changesOf(dataChanged)).isEmpty();
    assertThat(latestMetadataOf(KYB_OWNERSHIP_HISTORY))
        .isEqualTo(
            Map.of(
                "ownerships",
                List.of(
                    Map.of(
                        "code",
                        PERSONAL_CODE.value(),
                        "role",
                        "SHAREHOLDER",
                        "startDate",
                        "2024-03-01"),
                    Map.of(
                        "code",
                        "48888888888",
                        "role",
                        "SHAREHOLDER",
                        "startDate",
                        "2019-05-02",
                        "endDate",
                        "2024-02-29"))));
    assertThat(latestMetadataOf(KYB_ANNUAL_REPORTS))
        .isEqualTo(
            Map.of(
                "financialYears",
                List.of(Map.of("start", "01.01", "end", "31.12", "validFrom", "2019-05-02")),
                "annualReports",
                List.of(Map.of("periodStart", "2024-01-01", "periodEnd", "2024-12-31"))));
  }

  @Test
  void aNewlyFiledAnnualReportShowsAsAChangeOfTheAnnualReportsOnly() {
    var owner = boardMemberOwner(PERSONAL_CODE, 100.0).build();
    screenOnDay(0, companyWithHistory(owner, history(List.of())), SUBMISSION);

    var dataChanged =
        dataChangedOf(
            screenOnDay(1, companyWithHistory(owner, history(List.of(REPORT_2024))), RESCREENING));

    assertThat(changesOf(dataChanged))
        .containsExactly(
            Map.of(
                "check",
                "ANNUAL_REPORTS",
                "previousSuccess",
                true,
                "currentSuccess",
                true,
                "metadataChanged",
                true));
  }

  private static final AnnualReport REPORT_2024 =
      new AnnualReport(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));

  private static RegisterHistory history(List<AnnualReport> annualReports) {
    return new RegisterHistory(
        List.of(
            new KybOwnership(
                "48888888888",
                OwnershipRole.SHAREHOLDER,
                LocalDate.of(2019, 5, 2),
                LocalDate.of(2024, 2, 29)),
            new KybOwnership(
                PERSONAL_CODE.value(), OwnershipRole.SHAREHOLDER, LocalDate.of(2024, 3, 1), null)),
        List.of(new FinancialYear("01.01", "31.12", LocalDate.of(2019, 5, 2), null)),
        annualReports);
  }

  private static KybCompanyData companyWithHistory(
      KybRelatedPerson owner, RegisterHistory registerHistory) {
    var company = companyWith(owner);
    return new KybCompanyData(
        company.company(),
        company.personalCode(),
        company.status(),
        company.relatedPersons(),
        company.totalOwnership(),
        company.selfCertification(),
        company.countryCode(),
        company.fullAddress(),
        company.foundingDate(),
        company.representationRights(),
        registerHistory);
  }

  private Map<String, Object> latestMetadataOf(AmlCheckType type) {
    return amlCheckRepository.findAll().stream()
        .filter(check -> check.getType() == type)
        .max(Comparator.comparing(AmlCheck::getCreatedTime))
        .orElseThrow()
        .getMetadata();
  }

  private List<KybCheck> screenOnDay(
      final int day, final KybCompanyData data, final KybScreeningTrigger trigger) {
    ClockHolder.setClock(Clock.fixed(NOW.plus(day, DAYS), ZoneOffset.UTC));
    var results = kybScreeningService.screen(data, trigger);
    entityManager.flush();
    entityManager.clear();
    return results;
  }

  private static KybCheck dataChangedOf(final List<KybCheck> results) {
    return results.stream()
        .filter(check -> check.type() == KybCheckType.DATA_CHANGED)
        .findFirst()
        .orElseThrow();
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> changesOf(final KybCheck dataChanged) {
    return (List<Map<String, Object>>) dataChanged.metadata().get("changes");
  }

  private Map<String, Object> latestCompanyPartiesMetadata() {
    return amlCheckRepository.findAll().stream()
        .filter(check -> check.getType() == KYB_COMPANY_PARTIES)
        .max(Comparator.comparing(AmlCheck::getCreatedTime))
        .orElseThrow()
        .getMetadata();
  }

  private KybCompanyData companyFor(
      String registryCode, String activityCode, KybRelatedPerson owner) {
    return new KybCompanyData(
        new CompanyDto(
            new RegistryCode(registryCode), "Test OÜ", List.of(activityCode), LegalForm.OÜ),
        PERSONAL_CODE,
        R,
        List.of(owner),
        totalOwnershipOf(List.of(owner)),
        new SelfCertification(true, true, true),
        "EE",
        "Harju maakond, Tallinn, Pärnu mnt 1",
        null,
        List.of(),
        new RegisterHistory(List.of(), List.of(), List.of()));
  }
}
