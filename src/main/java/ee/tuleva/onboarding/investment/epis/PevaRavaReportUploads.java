package ee.tuleva.onboarding.investment.epis;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record PevaRavaReportUploads(
    @Nullable LocalDate r17UploadedOn, @Nullable LocalDate r21UploadedOn) {}
