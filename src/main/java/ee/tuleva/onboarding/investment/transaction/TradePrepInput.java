package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.report.LoadSource;
import ee.tuleva.onboarding.investment.report.ReportType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record TradePrepInput(
    ReportType name,
    TradePrepInputStatus status,
    List<FundGateFailure> failures,
    @Nullable LocalDate dataDate,
    @Nullable LoadSource source,
    @Nullable Instant loadedAt) {}
