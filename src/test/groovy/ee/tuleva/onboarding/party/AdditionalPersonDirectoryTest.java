package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerFixture.entityBuilder;
import static ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerFixture.unitOwnerBalanceEmbeddableBuilder;
import static ee.tuleva.onboarding.party.ParentChildLinkStatus.PENDING_KYC;
import static ee.tuleva.onboarding.party.RepresentationType.LEGAL_REPRESENTATIVE;
import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PERSONAL_CUSTODY;
import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PROPERTY_CUSTODY;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.aml.PersonRecord;
import ee.tuleva.onboarding.analytics.RegistryNames;
import ee.tuleva.onboarding.analytics.ThirdPillarAnalytics;
import ee.tuleva.onboarding.analytics.transaction.thirdpillar.AnalyticsThirdPillarTransactionRepository;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest
class AdditionalPersonDirectoryTest {

  private static final Instant NOW = Instant.parse("2027-03-03T10:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2027, 3, 3);
  private static final LocalDate SNAPSHOT = LocalDate.of(2027, 3, 2);
  private static final String CHILD_WITHOUT_UNITS = "60001019906";
  private static final String CHILD = "61506150006";
  private static final String SIBLING = "61508110000";
  private static final String MOTHER = "48709090311";
  private static final String FATHER = "39107050268";

  @Autowired private GuardianLookupRepository guardianLookupRepository;
  @Autowired private ParentChildLinkRepository parentChildLinkRepository;
  @Autowired private UnitOwnerRepository unitOwnerRepository;

  private AdditionalPersonDirectory directory;

  @BeforeEach
  void setUp() {
    directory =
        new AdditionalPersonDirectory(
            guardianLookupRepository,
            parentChildLinkRepository,
            new ThirdPillarAnalytics(
                mock(AnalyticsThirdPillarTransactionRepository.class), unitOwnerRepository),
            new RegistryNames(unitOwnerRepository),
            Clock.fixed(NOW, UTC));
    thirdPillarHolder(CHILD);
    thirdPillarHolder(SIBLING);
  }

  @Test
  void listsEachPersonOnceWithTheirName() {
    lookedUp(
        CHILD,
        TODAY.plusDays(1),
        new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"),
        new LookedUpGuardian(MOTHER, PERSONAL_CUSTODY, null, null),
        new LookedUpGuardian(FATHER, PROPERTY_CUSTODY, null, null));
    lookedUp(
        SIBLING, TODAY.plusYears(2), new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, null, null));

    assertThat(directory.all())
        .containsExactlyInAnyOrder(
            new PersonRecord(MOTHER, "Mari", "Maasikas"), new PersonRecord(FATHER, null, null));
  }

  @Test
  void leavesOutThoseOfNoHolder() {
    lookedUp(
        CHILD_WITHOUT_UNITS,
        TODAY.plusYears(1),
        new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"));

    assertThat(directory.all()).isEmpty();
  }

  @Test
  void takesTheNewestName() {
    lookedUp(
        CHILD,
        Instant.parse("2026-11-18T03:30:00Z"),
        TODAY.plusYears(1),
        new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"));
    lookedUp(
        SIBLING,
        Instant.parse("2026-12-30T03:30:00Z"),
        TODAY.plusYears(2),
        new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Tamm"));

    assertThat(directory.all()).containsExactly(new PersonRecord(MOTHER, "Mari", "Tamm"));
  }

  @Test
  void leavesOutAnExpiredLookup() {
    lookedUp(CHILD, TODAY, new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"));

    assertThat(directory.all()).isEmpty();
  }

  @Test
  void completesAMissingName() {
    lookedUp(
        CHILD,
        TODAY.plusYears(1),
        new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, null, null),
        new LookedUpGuardian(FATHER, PROPERTY_CUSTODY, null, null));
    parentChildLinkRepository.saveAndFlush(
        ParentChildLink.builder()
            .parentPersonalCode(MOTHER)
            .childPersonalCode(SIBLING)
            .relationshipType(LEGAL_REPRESENTATIVE)
            .status(PENDING_KYC)
            .validUntil(TODAY.plusYears(2))
            .parentFirstName("Mari")
            .parentLastName("Lingilt")
            .build());
    inTheRegistrySnapshot(MOTHER, "Mari", "Registrist");
    inTheRegistrySnapshot(FATHER, "Mati", "Registrist");

    assertThat(directory.all())
        .containsExactlyInAnyOrder(
            new PersonRecord(MOTHER, "Mari", "Lingilt"),
            new PersonRecord(FATHER, "Mati", "Registrist"));
  }

  private void lookedUp(String child, LocalDate validUntil, LookedUpGuardian... guardians) {
    lookedUp(child, Instant.parse("2026-11-18T03:30:00Z"), validUntil, guardians);
  }

  private void lookedUp(
      String child, Instant at, LocalDate validUntil, LookedUpGuardian... guardians) {
    guardianLookupRepository.saveAndFlush(
        new GuardianLookup(child, validUntil, at, UUID.randomUUID(), Set.of(guardians)));
  }

  private void thirdPillarHolder(String personalCode) {
    unitOwnerRepository.saveAndFlush(
        entityBuilder(personalCode, SNAPSHOT, SNAPSHOT.atTime(4, 30))
            .balances(List.of(unitOwnerBalanceEmbeddableBuilder("TUV100", "III").build()))
            .build());
  }

  private void inTheRegistrySnapshot(String personalCode, String firstName, String lastName) {
    unitOwnerRepository.saveAndFlush(
        entityBuilder(personalCode, SNAPSHOT, SNAPSHOT.atTime(4, 30))
            .firstName(firstName)
            .lastName(lastName)
            .balances(List.of())
            .build());
  }
}
