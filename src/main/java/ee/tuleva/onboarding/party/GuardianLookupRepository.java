package ee.tuleva.onboarding.party;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface GuardianLookupRepository extends JpaRepository<GuardianLookup, String> {

  @Query("SELECT lookup.childPersonalCode FROM GuardianLookup lookup")
  List<String> findAllChildPersonalCodes();

  @Query(
      """
      SELECT DISTINCT lookup FROM GuardianLookup lookup LEFT JOIN FETCH lookup.guardians
      WHERE lookup.validUntil > :today
      ORDER BY lookup.lookedUpAt DESC
      """)
  List<GuardianLookup> findCurrentNewestFirst(LocalDate today);

  @Modifying
  @Transactional
  @Query(
      value =
          """
          UPDATE guardian_lookup_guardian
          SET guardian_first_name = :firstName, guardian_last_name = :lastName
          WHERE guardian_personal_code = :guardianPersonalCode
            AND (guardian_first_name IS NULL OR guardian_last_name IS NULL)
          """,
      nativeQuery = true)
  int recordMissingGuardianName(String guardianPersonalCode, String firstName, String lastName);
}
