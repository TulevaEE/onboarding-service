package ee.tuleva.onboarding.investment.epis;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EpisReportSummaryRepository extends JpaRepository<EpisReportSummary, Long> {

  Optional<EpisReportSummary> findByUploadIdAndFund(Long uploadId, TulevaFund fund);

  List<EpisReportSummary> findByUploadId(Long uploadId);
}
