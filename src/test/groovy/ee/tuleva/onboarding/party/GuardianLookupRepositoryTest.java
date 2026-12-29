package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PERSONAL_CUSTODY;
import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PROPERTY_CUSTODY;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.populationregister.CustodyRight;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

@DataJpaTest
class GuardianLookupRepositoryTest {

  private static final String CHILD = "61506150006";
  private static final String OTHER_CHILD = "61508110000";
  private static final String MOTHER = "48709090311";
  private static final String FATHER = "39107050268";

  @Autowired private TestEntityManager entityManager;
  @Autowired private GuardianLookupRepository repository;

  @Test
  void recordsAGuardiansMissingNameOnEveryCustodyOfEveryChild() {
    save(
        CHILD,
        unnamed(MOTHER, PROPERTY_CUSTODY),
        unnamed(MOTHER, PERSONAL_CUSTODY),
        unnamed(FATHER, PROPERTY_CUSTODY));
    save(OTHER_CHILD, unnamed(MOTHER, PROPERTY_CUSTODY));

    assertThat(repository.recordMissingGuardianName(MOTHER, "Mari", "Maasikas")).isEqualTo(3);
    entityManager.clear();

    assertThat(guardiansOf(CHILD))
        .containsExactlyInAnyOrder(
            new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"),
            new LookedUpGuardian(MOTHER, PERSONAL_CUSTODY, "Mari", "Maasikas"),
            unnamed(FATHER, PROPERTY_CUSTODY));
    assertThat(guardiansOf(OTHER_CHILD))
        .containsExactly(new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"));
  }

  @Test
  void leavesARecordedNameAsItIs() {
    save(CHILD, new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"));

    assertThat(repository.recordMissingGuardianName(MOTHER, "Mari", "Tamm")).isZero();
  }

  @Test
  void replacesTheUnnamedGuardiansOfAChildLookedUpAgain() {
    save(CHILD, unnamed(MOTHER, PROPERTY_CUSTODY), unnamed(FATHER, PROPERTY_CUSTODY));

    save(
        CHILD,
        new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"),
        unnamed(FATHER, PERSONAL_CUSTODY));

    assertThat(guardiansOf(CHILD))
        .containsExactlyInAnyOrder(
            new LookedUpGuardian(MOTHER, PROPERTY_CUSTODY, "Mari", "Maasikas"),
            unnamed(FATHER, PERSONAL_CUSTODY));
  }

  private Set<LookedUpGuardian> guardiansOf(String child) {
    return repository.findById(child).orElseThrow().getGuardians();
  }

  private void save(String child, LookedUpGuardian... guardians) {
    repository.save(
        new GuardianLookup(
            child,
            LocalDate.parse("2033-06-15"),
            Instant.parse("2026-11-18T03:30:00Z"),
            UUID.randomUUID(),
            Set.of(guardians)));
    entityManager.flush();
    entityManager.clear();
  }

  private static LookedUpGuardian unnamed(String guardian, CustodyRight.Type custodyType) {
    return new LookedUpGuardian(guardian, custodyType, null, null);
  }
}
