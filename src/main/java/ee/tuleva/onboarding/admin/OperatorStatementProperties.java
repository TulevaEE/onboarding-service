package ee.tuleva.onboarding.admin;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;

@ConfigurationProperties("admin.operator-statement")
record OperatorStatementProperties(Map<String, Resource> publicKeys) {

  OperatorStatementProperties(@Nullable Map<String, Resource> publicKeys) {
    this.publicKeys = publicKeys == null ? Map.of() : Map.copyOf(publicKeys);
  }
}
