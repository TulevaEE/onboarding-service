package ee.tuleva.onboarding.investment.epis;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PevaRavaLimitNotices {

  private static final PevaRavaReportUploads NOTHING_UPLOADED =
      new PevaRavaReportUploads(null, null);

  private final PevaRavaPeriodService periodService;
  private final PevaRavaLimitCalendar calendar;
  private final PevaRavaCycleRepository cycleRepository;
  private final PevaRavaFlowService flowService;

  Optional<PevaRavaLimitNotice> current(LocalDate today) {
    return periodService
        .getCurrentPeriod(today)
        .map(period -> forExecution(period.cycle().execDate()));
  }

  PevaRavaLimitNotice forExecution(LocalDate executionDate) {
    return new PevaRavaLimitNotice(
        calendar.datesFor(executionDate),
        cycleRepository.findUploadsByExecDate(executionDate).orElse(NOTHING_UPLOADED),
        Map.of());
  }

  Optional<PevaRavaLimitNotice> currentWithLimits(LocalDate today) {
    return current(today)
        .map(
            notice ->
                notice.withLimits(PevaRavaPaymentLimit.perFund(flowService.calculateFlows(today))));
  }
}
