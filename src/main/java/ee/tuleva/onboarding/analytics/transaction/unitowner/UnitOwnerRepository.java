package ee.tuleva.onboarding.analytics.transaction.unitowner;

import ee.tuleva.onboarding.analytics.RegistryName;
import ee.tuleva.onboarding.analytics.ThirdPillarHolder;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface UnitOwnerRepository extends JpaRepository<UnitOwner, Long> {

  Optional<UnitOwner> findByPersonalIdAndSnapshotDate(String personalId, LocalDate snapshotDate);

  List<UnitOwner> findBySnapshotDate(LocalDate snapshotDate);

  boolean existsBySnapshotDate(LocalDate snapshotDate);

  @Query(
      """
      SELECT COUNT(uo) > 0 FROM UnitOwner uo
      WHERE uo.personalId = :personalCode
        AND uo.p2ravaStatus = 'R'
        AND uo.snapshotDate = (SELECT MAX(latest.snapshotDate) FROM UnitOwner latest)
      """)
  boolean hasLeftSecondPillar(String personalCode);

  @Query(
      """
      SELECT COUNT(uo) > 0 FROM UnitOwner uo
      WHERE uo.personalId = :personalCode
        AND (uo.p2fpaaDate IS NOT NULL
          OR uo.p2plavDate IS NOT NULL
          OR uo.p2ykvaDate IS NOT NULL
          OR (uo.p2dutyEnd IS NOT NULL AND uo.p2ravaDate IS NULL AND uo.p2mmteDate IS NULL))
        AND uo.snapshotDate = (SELECT MAX(latest.snapshotDate) FROM UnitOwner latest)
      """)
  boolean contributionsCannotRestart(String personalCode);

  @Query(
      """
      SELECT uo FROM UnitOwner uo
      WHERE uo.personalId = :personalCode
        AND uo.snapshotDate = (SELECT MAX(latest.snapshotDate) FROM UnitOwner latest)
      """)
  Optional<UnitOwner> findInLatestSnapshot(String personalCode);

  @Query(
      """
      SELECT DISTINCT new ee.tuleva.onboarding.analytics.ThirdPillarHolder(
          uo.personalId, uo.firstName, uo.lastName, uo.country)
      FROM UnitOwner uo JOIN uo.balances balance
      WHERE balance.securityShortName = 'TUV100'
        AND uo.snapshotDate = (SELECT MAX(latest.snapshotDate) FROM UnitOwner latest)
      """)
  List<ThirdPillarHolder> findThirdPillarHoldersInLatestSnapshot();

  @Query(
      """
      SELECT new ee.tuleva.onboarding.analytics.RegistryName(
          uo.personalId, uo.firstName, uo.lastName)
      FROM UnitOwner uo
      WHERE uo.personalId IN :personalCodes
        AND TRIM(uo.firstName) <> '' AND TRIM(uo.lastName) <> ''
        AND uo.snapshotDate = (SELECT MAX(latest.snapshotDate) FROM UnitOwner latest)
      """)
  List<RegistryName> findNamesInLatestSnapshot(Collection<String> personalCodes);

  @Query("SELECT DISTINCT uo.snapshotDate FROM UnitOwner uo")
  List<LocalDate> findDistinctSnapshotDates();

  @Modifying
  @Transactional
  @Query("DELETE FROM UnitOwner uo WHERE uo.snapshotDate IN :snapshotDates")
  int deleteBySnapshotDateIn(List<LocalDate> snapshotDates);

  @Query("SELECT MAX(uo.snapshotDate) FROM UnitOwner uo")
  Optional<LocalDate> findLatestSnapshotDate();

  @Query("SELECT DISTINCT uo.personalId FROM UnitOwner uo WHERE uo.snapshotDate = :snapshotDate")
  List<String> findDistinctPersonalIdsBySnapshotDate(LocalDate snapshotDate);
}
