package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerFixture.entityBuilder;
import static ee.tuleva.onboarding.party.ParentChildLinkStatus.ACTIVE;
import static ee.tuleva.onboarding.party.ParentChildLinkStatus.PENDING_KYC;
import static ee.tuleva.onboarding.party.RepresentationType.LEGAL_REPRESENTATIVE;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.analytics.RegistryNames;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerRepository;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

@DataJpaTest
class ParentNameFillServiceTest {

  private static final String PARENT = "38001085718";
  private static final String CHILD = "61506150006";
  private static final String SIBLING = "61508110000";
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

  @Autowired private ParentChildLinkRepository links;
  @Autowired private UserRepository users;
  @Autowired private UnitOwnerRepository unitOwners;
  @Autowired private TestEntityManager entityManager;

  private ParentNameFillService service;

  @BeforeEach
  void setUp() {
    service =
        new ParentNameFillService(
            links,
            users,
            new RegistryNames(unitOwners),
            Clock.fixed(TODAY.atStartOfDay(UTC).toInstant(), UTC));
  }

  @Test
  void namesAParentOnEveryLinkTheWayTheAppWritesNames() {
    link(CHILD, null);
    link(SIBLING, null);
    inTheRegistry(TODAY, "MARI-LIIS", "MAASIKAS");

    assertThat(fill()).isEqualTo(new ParentNameFill(1, 1, 0));

    assertThat(links.findAll())
        .hasSize(2)
        .allSatisfy(
            link -> {
              assertThat(link.getParentFirstName()).isEqualTo("Mari-Liis");
              assertThat(link.getParentLastName()).isEqualTo("Maasikas");
            });
  }

  @Test
  void namesAGuardianOnAnActiveLink() {
    link(CHILD, null, ACTIVE);
    inTheRegistry(TODAY, "Mari", "Maasikas");

    assertThat(fill()).isEqualTo(new ParentNameFill(1, 1, 0));

    assertThat(links.findAll())
        .singleElement()
        .satisfies(link -> assertThat(link.hasRecordedParentName()).isTrue());
  }

  @Test
  void leavesOutAParentWithAUserAccount() {
    link(CHILD, null);
    inTheRegistry(TODAY, "Mari", "Maasikas");
    users.save(
        User.builder()
            .personalCode(PARENT)
            .firstName("Mari")
            .lastName("Maasikas")
            .active(true)
            .build());

    assertThat(fill()).isEqualTo(new ParentNameFill(0, 0, 0));
  }

  @Test
  void leavesOutAParentNamedOnAnotherLink() {
    link(CHILD, null);
    link(SIBLING, "Mari");

    assertThat(fill()).isEqualTo(new ParentNameFill(0, 0, 0));
  }

  @Test
  void countsAParentWithABlankRegistryNameAsRemaining() {
    link(CHILD, null);
    inTheRegistry(TODAY, "Mari", " ");

    assertThat(fill()).isEqualTo(new ParentNameFill(1, 0, 1));
  }

  @Test
  void countsAParentOnlyAnEarlierSnapshotNamesAsRemaining() {
    link(CHILD, null);
    inTheRegistry(TODAY.minusDays(1), "Mari", "Maasikas");
    unitOwners.save(entityBuilder("38888888882", TODAY, TODAY.atStartOfDay()).build());

    assertThat(fill()).isEqualTo(new ParentNameFill(1, 0, 1));
  }

  private ParentNameFill fill() {
    ParentNameFill fill = service.fillFromRegistrySnapshot();
    entityManager.clear();
    return fill;
  }

  private void link(String childPersonalCode, @Nullable String parentFirstName) {
    link(childPersonalCode, parentFirstName, PENDING_KYC);
  }

  private void link(
      String childPersonalCode, @Nullable String parentFirstName, ParentChildLinkStatus status) {
    links.save(
        ParentChildLink.builder()
            .parentPersonalCode(PARENT)
            .childPersonalCode(childPersonalCode)
            .relationshipType(LEGAL_REPRESENTATIVE)
            .validUntil(LocalDate.of(2033, 6, 15))
            .status(status)
            .parentFirstName(parentFirstName)
            .parentLastName(parentFirstName == null ? null : "Maasikas")
            .build());
  }

  private void inTheRegistry(LocalDate snapshotDate, String firstName, String lastName) {
    unitOwners.save(
        entityBuilder(PARENT, snapshotDate, snapshotDate.atStartOfDay())
            .firstName(firstName)
            .lastName(lastName)
            .build());
  }
}
