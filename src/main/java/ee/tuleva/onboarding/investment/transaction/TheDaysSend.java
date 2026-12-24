package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.DayPackage;
import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
record TheDaysSend(
    OrderSender sender,
    @Nullable String confirmedFingerprint,
    int packageNumber,
    @Nullable DashboardSend dashboard) {

  private static final int FIRST_PACKAGE = 1;

  static TheDaysSend byToken(
      OrderSender sender, @Nullable DayFilesFingerprint confirmedFingerprint) {
    return new TheDaysSend(
        sender,
        confirmedFingerprint == null ? null : confirmedFingerprint.value(),
        FIRST_PACKAGE,
        null);
  }

  static TheDaysSend fromTheDashboard(DashboardSend send) {
    return new TheDaysSend(send.sender(), send.confirmedFingerprint(), send.packageNumber(), send);
  }

  DayPackage dayPackageMadeAt(Instant now) {
    var stamp = new FileStamp(now, packageNumber);
    return dashboard == null
        ? new DayPackage(stamp, null, Map.of())
        : new DayPackage(stamp, dashboard.confirmations().packageVersion(), dashboard.emailTexts());
  }

  @Nullable DashboardPackage dashboardPackage() {
    return dashboard == null ? null : dashboard.dashboardPackage();
  }

  Map<String, Object> finalizedPayload(long orderSendId) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("orderSendId", orderSendId);
    payload.put("packageNumber", packageNumber);
    payload.put("sentBy", sender.email());
    if (dashboard != null) {
      payload.put("dashboard", dashboard.evidence());
    }
    return payload;
  }
}
