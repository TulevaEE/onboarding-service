package ee.tuleva.onboarding.testsupport;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import org.springframework.util.ObjectUtils;
import tools.jackson.databind.json.JsonMapper;

public class SpringContextSharingListener implements TestExecutionListener, Ordered {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final @Nullable Path report;

  public SpringContextSharingListener() {
    this(reportOfThisGradleWorker());
  }

  SpringContextSharingListener(@Nullable Path report) {
    this.report = report;
  }

  private static @Nullable Path reportOfThisGradleWorker() {
    var worker = System.getProperty("org.gradle.test.worker");
    return worker == null
        ? null
        : Path.of("build/metrics/test-contexts", "worker-" + worker + ".jsonl");
  }

  @Override
  public int getOrder() {
    return Ordered.LOWEST_PRECEDENCE;
  }

  @Override
  public void afterTestClass(TestContext testContext) throws IOException {
    if (report == null || !testContext.hasApplicationContext()) {
      return;
    }
    var sharing =
        new Sharing(
            topLevelClassOf(testContext.getTestClass()).getName().replace('.', '/'),
            ObjectUtils.getIdentityHexString(testContext.getApplicationContext()));
    Files.createDirectories(report.getParent());
    Files.writeString(report, JSON.writeValueAsString(sharing) + "\n", CREATE, APPEND);
  }

  private static Class<?> topLevelClassOf(Class<?> testClass) {
    var enclosing = testClass.getEnclosingClass();
    return enclosing == null ? testClass : topLevelClassOf(enclosing);
  }

  record Sharing(String testClass, String context) {}
}
