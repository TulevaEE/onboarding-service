package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerFixture.entityBuilder;
import static ee.tuleva.onboarding.party.ParentChildLinkStatus.PENDING_KYC;
import static ee.tuleva.onboarding.party.RepresentationType.LEGAL_REPRESENTATIVE;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterPerson.Status.ALIVE;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.aml.SavingsFundGuardian;
import ee.tuleva.onboarding.analytics.RegistryNames;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerRepository;
import ee.tuleva.onboarding.party.ParentChildLink;
import ee.tuleva.onboarding.party.ParentChildLinkRepository;
import ee.tuleva.onboarding.party.ParentChildLinkService;
import ee.tuleva.onboarding.party.ParentNameFill;
import ee.tuleva.onboarding.party.ParentNameFillService;
import ee.tuleva.onboarding.party.RegisterPersonLookupService;
import ee.tuleva.onboarding.populationregister.PopulationRegisterClient;
import ee.tuleva.onboarding.populationregister.PopulationRegisterPerson;
import ee.tuleva.onboarding.populationregister.PopulationRegisterResult;
import ee.tuleva.onboarding.populationregister.ResidentPerson;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  ParentChildLinkService.class,
  ParentNameFillService.class,
  RegisterPersonLookupService.class,
  RegistryNames.class,
  SavingsFundCustomerDirectory.class,
  SavingsFundOnboardingRepository.class
})
class ParentNameFillIntegrationTest {

  private static final String CHILD = "61506150006";
  private static final String IN_THE_REGISTRY = "38001085718";
  private static final String NOT_IN_THE_REGISTRY = "60001019906";
  private static final String REQUESTER = "38812121215";
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

  @Autowired private ParentNameFillService parentNameFillService;
  @Autowired private RegisterPersonLookupService registerPersonLookupService;
  @Autowired private SavingsFundCustomerDirectory customerDirectory;
  @Autowired private ParentChildLinkRepository parentChildLinkRepository;
  @Autowired private UnitOwnerRepository unitOwnerRepository;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private TestEntityManager entityManager;
  @MockitoBean private PopulationRegisterClient populationRegisterClient;
  @MockitoBean private Clock clock;

  @BeforeEach
  void setUp() {
    given(clock.instant()).willReturn(TODAY.atStartOfDay(UTC).toInstant());
    given(clock.getZone()).willReturn(UTC);
    jdbcClient
        .sql(
            "INSERT INTO savings_fund_onboarding (code, type, status) VALUES (:code, 'PERSON', 'COMPLETED')")
        .param("code", CHILD)
        .update();
    link(IN_THE_REGISTRY);
    link(NOT_IN_THE_REGISTRY);
    unitOwnerRepository.saveAndFlush(
        entityBuilder(IN_THE_REGISTRY, TODAY, LocalDateTime.of(2026, 12, 1, 4, 30))
            .firstName("MARI")
            .lastName("MAASIKAS")
            .build());
  }

  @Test
  void theDirectoryListsTheFilledNameWithItsOwnParent() {
    assertThat(fill()).isEqualTo(new ParentNameFill(2, 1, 1));

    assertThat(customerDirectory.guardians())
        .containsExactlyInAnyOrder(
            new SavingsFundGuardian(IN_THE_REGISTRY, "Mari", "Maasikas"),
            new SavingsFundGuardian(NOT_IN_THE_REGISTRY, null, null));
  }

  @Test
  void aSecondFillFindsOnlyTheRemainingParent() {
    fill();

    assertThat(fill()).isEqualTo(new ParentNameFill(1, 0, 1));
  }

  @Test
  void theDirectoryListsTheNameFromARegisterLookup() {
    given(populationRegisterClient.fetchPersonWithResidenceFresh(REQUESTER, NOT_IN_THE_REGISTRY))
        .willReturn(
            new PopulationRegisterResult<>(
                new ResidentPerson(
                    new PopulationRegisterPerson(
                        NOT_IN_THE_REGISTRY,
                        "Mati",
                        "Maasikas",
                        null,
                        ALIVE,
                        "EE",
                        List.of("EE"),
                        List.of()),
                    "EE"),
                UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11")));
    fill();

    registerPersonLookupService.lookUpWithResidence(REQUESTER, NOT_IN_THE_REGISTRY);
    entityManager.clear();

    assertThat(customerDirectory.guardians())
        .containsExactlyInAnyOrder(
            new SavingsFundGuardian(IN_THE_REGISTRY, "Mari", "Maasikas"),
            new SavingsFundGuardian(NOT_IN_THE_REGISTRY, "Mati", "Maasikas"));
  }

  private ParentNameFill fill() {
    ParentNameFill fill = parentNameFillService.fillFromRegistrySnapshot();
    entityManager.clear();
    return fill;
  }

  private void link(String parentPersonalCode) {
    parentChildLinkRepository.saveAndFlush(
        ParentChildLink.builder()
            .parentPersonalCode(parentPersonalCode)
            .childPersonalCode(CHILD)
            .relationshipType(LEGAL_REPRESENTATIVE)
            .validUntil(LocalDate.of(2033, 6, 15))
            .status(PENDING_KYC)
            .build());
  }
}
