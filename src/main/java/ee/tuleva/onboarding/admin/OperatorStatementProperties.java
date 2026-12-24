package ee.tuleva.onboarding.admin;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties("admin.operator-statement")
record OperatorStatementProperties(
    Map<String, Resource> publicKeys,
    Map<String, MachineKey> machineKeys,
    String audience,
    DataSize maxBodySize) {

  static final String THIS_SERVICE = "onboarding-service";
  static final DataSize LARGEST_ADMIN_REQUEST_BODY = DataSize.ofMegabytes(1);

  OperatorStatementProperties(
      @Nullable Map<String, Resource> publicKeys,
      @Nullable Map<String, MachineKey> machineKeys,
      @Nullable String audience,
      @Nullable DataSize maxBodySize) {
    this.publicKeys = publicKeys == null ? Map.of() : Map.copyOf(publicKeys);
    this.machineKeys = machineKeys == null ? Map.of() : Map.copyOf(machineKeys);
    this.audience = audience == null ? THIS_SERVICE : audience;
    this.maxBodySize =
        readablePastByOneByte(maxBodySize == null ? LARGEST_ADMIN_REQUEST_BODY : maxBodySize);
  }

  record MachineKey(Resource publicKey, String path) {}

  private static DataSize readablePastByOneByte(DataSize maxBodySize) {
    long bytes = maxBodySize.toBytes();
    if (bytes < 1 || bytes >= Integer.MAX_VALUE) {
      throw new IllegalStateException(
          "Operator statement max body size out of range: maxBodySize=" + maxBodySize);
    }
    return maxBodySize;
  }

  int maxBodyBytes() {
    return Math.toIntExact(maxBodySize.toBytes());
  }
}
