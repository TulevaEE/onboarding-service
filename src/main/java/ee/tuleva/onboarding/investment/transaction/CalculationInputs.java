package ee.tuleva.onboarding.investment.transaction;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

record CalculationInputs(
    @Nullable Long r16UploadId,
    @Nullable Long r17UploadId,
    @Nullable Long r21UploadId,
    @Nullable Long r45UploadId,
    @Nullable Long positionsReportId) {

  static final String KEY = "inputReports";

  Map<String, @Nullable Object> payload() {
    Map<String, @Nullable Object> payload = new LinkedHashMap<>();
    payload.put("r16UploadId", r16UploadId);
    payload.put("r17UploadId", r17UploadId);
    payload.put("r21UploadId", r21UploadId);
    payload.put("r45UploadId", r45UploadId);
    payload.put("positionsReportId", positionsReportId);
    return payload;
  }
}
