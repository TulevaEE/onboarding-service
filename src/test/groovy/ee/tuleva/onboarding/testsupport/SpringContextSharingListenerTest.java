package ee.tuleva.onboarding.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ee.tuleva.onboarding.testsupport.SpringContextSharingListener.Sharing;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestContextManager;
import tools.jackson.databind.json.JsonMapper;

class SpringContextSharingListenerTest {

  private static final String THIS_TEST_CLASS =
      "ee/tuleva/onboarding/testsupport/SpringContextSharingListenerTest";

  @TempDir Path reports;

  @Test
  void reportsClassesThatRanOnOneContextUnderTheSameContextAndTheirTopLevelClass()
      throws Exception {
    var report = reports.resolve("worker-1.jsonl");
    var listener = new SpringContextSharingListener(report);

    finishOnItsContext(listener, FirstClassOnSharedContext.class);
    finishOnItsContext(listener, SecondClassOnSharedContext.class);
    finishOnItsContext(listener, ClassOnItsOwnContext.class);

    var reported = read(report);
    assertThat(reported).extracting(Sharing::testClass).containsOnly(THIS_TEST_CLASS);
    assertThat(reported).hasSize(3);
    assertThat(reported.get(0).context()).isEqualTo(reported.get(1).context());
    assertThat(reported.get(2).context()).isNotEqualTo(reported.get(0).context());
  }

  @Test
  void reportsNothingForAClassThatNeverLoadedAContext() throws Exception {
    var report = reports.resolve("worker-1.jsonl");
    var listener = new SpringContextSharingListener(report);

    listener.afterTestClass(
        new TestContextManager(ClassThatNeverLoadsItsContext.class).getTestContext());

    assertThat(report).doesNotExist();
  }

  @Test
  void reportsNothingOutsideGradle() {
    var listener = new SpringContextSharingListener(null);

    assertThatCode(() -> finishOnItsContext(listener, FirstClassOnSharedContext.class))
        .doesNotThrowAnyException();
  }

  private static void finishOnItsContext(SpringContextSharingListener listener, Class<?> testClass)
      throws Exception {
    var testContext = new TestContextManager(testClass).getTestContext();
    testContext.getApplicationContext();
    listener.afterTestClass(testContext);
  }

  private static List<Sharing> read(Path report) throws Exception {
    var json = JsonMapper.builder().build();
    return Files.readAllLines(report).stream()
        .map(line -> json.readValue(line, Sharing.class))
        .toList();
  }

  @Configuration
  static class SharedConfiguration {}

  @Configuration
  static class OwnConfiguration {}

  @ContextConfiguration(classes = SharedConfiguration.class)
  static class FirstClassOnSharedContext {}

  @ContextConfiguration(classes = SharedConfiguration.class)
  static class SecondClassOnSharedContext {}

  @ContextConfiguration(classes = OwnConfiguration.class)
  static class ClassOnItsOwnContext {}

  @Configuration
  static class NeverLoadedConfiguration {}

  @ContextConfiguration(classes = NeverLoadedConfiguration.class)
  static class ClassThatNeverLoadsItsContext {}
}
