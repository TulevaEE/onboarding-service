package ee.tuleva.onboarding.investment.epis;

import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Map;

public record EpisReportIngestionResult(
    Long reportId,
    Long uploadId,
    ReportType reportType,
    LocalDate reportDate,
    EpisReportPeriod period,
    Map<TulevaFund, Map<String, Object>> fundSummaries) {}
