package ee.tuleva.onboarding.investment.officialvalues;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface OfficialValuesCheckRepository extends Repository<OfficialValuesCheck, Long> {

  OfficialValuesCheck save(OfficialValuesCheck check);

  Optional<OfficialValuesCheck> findById(Long id);

  @Query(
      """
      SELECT c FROM OfficialValuesCheck c
      WHERE c.verdict = ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE
      AND c.effectiveFrom <= :today
      AND NOT EXISTS (SELECT a FROM OfficialValuesApplication a WHERE a.checkId = c.id)
      ORDER BY c.effectiveFrom, c.id
      """)
  List<OfficialValuesCheck> findUndecidedApplicableAsOf(LocalDate today);

  @Query(
      """
      SELECT count(c) > 0 FROM OfficialValuesCheck c
      WHERE c.document = :document AND c.version = :version AND c.kind = :kind AND c.id > :id
      AND c.verdict = ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE
      """)
  boolean hasALaterApplicableCheck(
      String document, String version, OfficialValueKind kind, long id);

  @Query(
      """
      SELECT c FROM OfficialValuesCheck c
      WHERE c.kind = :kind
      AND c.verdict = ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE
      AND NOT EXISTS (
        SELECT l FROM OfficialValuesCheck l
        WHERE l.document = c.document AND l.version = c.version AND l.kind = c.kind
        AND l.verdict = ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE
        AND l.id > c.id)
      ORDER BY c.id DESC
      """)
  List<OfficialValuesCheck> findLatestApplicableOfEachVersion(OfficialValueKind kind);
}
