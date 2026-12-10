package ee.tuleva.onboarding.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;

class SpringContextGroupsTest {

  @TempDir Path classesDir;

  @Test
  void groupsTestClassesThatSpringWouldRunOnOneCachedContext() {
    var groups =
        SpringContextGroups.of(
            Stream.of(
                FirstClassOnSharedContext.class,
                SecondClassOnSharedContext.class,
                ClassWithItsOwnProperties.class,
                PlainUnitTest.class));

    assertThat(groups)
        .containsExactlyInAnyOrder(
            Set.of(FirstClassOnSharedContext.class, SecondClassOnSharedContext.class),
            Set.of(ClassWithItsOwnProperties.class));
  }

  @Test
  void findsTheTestClassesInACompiledClassesDirectory() throws Exception {
    var packageDir =
        Files.createDirectories(classesDir.resolve("ee/tuleva/onboarding/testsupport"));
    Files.createFile(packageDir.resolve("SpringContextGroupsTest$FirstClassOnSharedContext.class"));
    Files.createFile(packageDir.resolve("SpringContextGroupsTest$PlainUnitTest.class"));
    Files.createFile(packageDir.resolve("readme.txt"));

    assertThat(SpringContextGroups.classesIn(classesDir))
        .containsExactlyInAnyOrder(FirstClassOnSharedContext.class, PlainUnitTest.class);
  }

  @Configuration
  static class SharedConfiguration {}

  @ContextConfiguration(classes = SharedConfiguration.class)
  static class FirstClassOnSharedContext {}

  @ContextConfiguration(classes = SharedConfiguration.class)
  static class SecondClassOnSharedContext {}

  @ContextConfiguration(classes = SharedConfiguration.class)
  @TestPropertySource(properties = "a.property=of its own")
  static class ClassWithItsOwnProperties {}

  static class PlainUnitTest {}
}
