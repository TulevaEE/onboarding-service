package ee.tuleva.onboarding.mandate.processor;

import ee.tuleva.onboarding.mandate.Mandate;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

public interface MandateProcessRepository extends CrudRepository<MandateProcess, Long> {

  public MandateProcess findOneByProcessId(String processId);

  public List<MandateProcess> findAllByMandate(Mandate mandate);

  @Query(
      """
      select m from Mandate m
      left join m.mandateBatch b
      where m.createdDate >= :from
        and m.createdDate < :to
        and (m.mandate is not null or b.file is not null)
        and (not exists (select p.id from MandateProcess p where p.mandate = m)
          or exists (select p.id from MandateProcess p where p.mandate = m and p.successful is null)
          or exists (
            select p.id from MandateProcess p
            where p.mandate = m and p.successful = false and p.errorCode is null))
      order by m.createdDate, m.id
      """)
  List<Mandate> findSignedMandatesWithoutResult(Instant from, Instant to);
}
