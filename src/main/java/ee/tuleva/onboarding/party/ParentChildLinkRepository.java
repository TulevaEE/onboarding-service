package ee.tuleva.onboarding.party;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface ParentChildLinkRepository extends JpaRepository<ParentChildLink, UUID> {

  List<ParentChildLink> findByParentPersonalCodeAndStatusAndSuspendedAtIsNullAndValidUntilAfter(
      String parentPersonalCode, ParentChildLinkStatus status, LocalDate date);

  List<ParentChildLink> findByChildPersonalCodeAndStatusAndSuspendedAtIsNullAndValidUntilAfter(
      String childPersonalCode, ParentChildLinkStatus status, LocalDate date);

  List<ParentChildLink> findByChildPersonalCodeAndValidUntilAfter(
      String childPersonalCode, LocalDate date);

  List<ParentChildLink> findByParentPersonalCodeIn(Collection<String> parentPersonalCodes);

  List<ParentChildLink> findBySuspendedAtIsNullAndValidUntilAfter(LocalDate date);

  List<ParentChildLink> findByStatusAndSuspendedAtIsNullAndValidUntilAfter(
      ParentChildLinkStatus status, LocalDate date);

  List<ParentChildLink>
      findByParentPersonalCodeAndChildPersonalCodeAndStatusInAndSuspendedAtIsNullAndValidUntilAfter(
          String parentPersonalCode,
          String childPersonalCode,
          Collection<ParentChildLinkStatus> statuses,
          LocalDate date);

  Optional<ParentChildLink> findByParentPersonalCodeAndChildPersonalCodeAndRelationshipType(
      String parentPersonalCode, String childPersonalCode, RepresentationType relationshipType);

  boolean existsByChildPersonalCodeAndRelationshipTypeAndValidUntilAfter(
      String childPersonalCode, RepresentationType relationshipType, LocalDate date);

  @Modifying
  @Transactional
  @Query(
      """
      UPDATE ParentChildLink link
      SET link.parentFirstName = :firstName, link.parentLastName = :lastName
      WHERE link.parentPersonalCode = :parentPersonalCode
        AND (link.parentFirstName IS NULL OR link.parentLastName IS NULL)
      """)
  int recordMissingParentName(String parentPersonalCode, String firstName, String lastName);
}
