package ee.tuleva.onboarding.aml.alert;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "tkf-volume-alert")
record TkfVolumeAlertProperties(BigDecimal newClientMonthly, BigDecimal existingClientMonthly) {

  TkfVolumeAlertProperties {
    requirePositive("new-client-monthly", newClientMonthly);
    requirePositive("existing-client-monthly", existingClientMonthly);
  }

  private static void requirePositive(String property, @Nullable BigDecimal value) {
    if (value == null || value.signum() <= 0) {
      throw new IllegalStateException(
          "TKF volume alert misconfigured: property=tkf-volume-alert."
              + property
              + ", value="
              + value);
    }
  }
}
