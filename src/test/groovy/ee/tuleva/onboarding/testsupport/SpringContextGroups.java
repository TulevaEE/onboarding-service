package ee.tuleva.onboarding.testsupport;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toSet;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.BootstrapWith;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.ContextHierarchy;
import org.springframework.test.context.MergedContextConfiguration;
import org.springframework.test.context.TestContextAnnotationUtils;

public final class SpringContextGroups {

  private SpringContextGroups() {}

  public static void main(String[] args) throws IOException {
    var report = Path.of(args[args.length - 1]);
    var groups =
        List.copyOf(
            of(
                Arrays.stream(args, 0, args.length - 1)
                    .map(Path::of)
                    .filter(Files::isDirectory)
                    .flatMap(classesDir -> classesIn(classesDir).stream())));
    var lines =
        IntStream.range(0, groups.size())
            .boxed()
            .flatMap(
                group -> {
                  var topLevelClasses = topLevelClassNamesOf(groups.get(group));
                  return topLevelClasses.size() < 2
                      ? Stream.empty()
                      : topLevelClasses.stream().map(testClass -> testClass + "\t" + group);
                })
            .toList();
    Files.createDirectories(report.getParent());
    Files.write(report, lines);
  }

  static Collection<Set<Class<?>>> of(Stream<Class<?>> testClasses) {
    return testClasses
        .filter(SpringContextGroups::loadsASpringContext)
        .flatMap(
            testClass ->
                mergedConfigurationOf(testClass)
                    .map(
                        config ->
                            Map.<MergedContextConfiguration, Class<?>>entry(config, testClass))
                    .stream())
        .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toSet())))
        .values();
  }

  static List<Class<?>> classesIn(Path classesDir) {
    try (var files = Files.walk(classesDir)) {
      return files
          .map(file -> classesDir.relativize(file).toString())
          .filter(file -> file.endsWith(".class") && !file.contains("-"))
          .<Class<?>>map(
              file -> load(file.substring(0, file.length() - ".class".length()).replace('/', '.')))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Class<?> load(String binaryName) {
    try {
      return Class.forName(binaryName, false, SpringContextGroups.class.getClassLoader());
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(
          "Compiled test class cannot be loaded: class=" + binaryName, e);
    }
  }

  private static boolean loadsASpringContext(Class<?> testClass) {
    return !testClass.isInterface()
        && !Modifier.isAbstract(testClass.getModifiers())
        && TestContextAnnotationUtils.findAnnotationDescriptorForTypes(
                testClass, ContextConfiguration.class, ContextHierarchy.class, BootstrapWith.class)
            != null;
  }

  private static Optional<MergedContextConfiguration> mergedConfigurationOf(Class<?> testClass) {
    try {
      return Optional.of(
          BootstrapUtils.resolveTestContextBootstrapper(testClass)
              .buildMergedContextConfiguration());
    } catch (RuntimeException | LinkageError e) {
      System.err.println(
          "Test class left out of the Spring context groups: testClass="
              + testClass.getName()
              + ", error="
              + e);
      return Optional.empty();
    }
  }

  private static Set<String> topLevelClassNamesOf(Set<Class<?>> testClasses) {
    return testClasses.stream()
        .map(testClass -> topLevelClassOf(testClass).getName().replace('.', '/'))
        .collect(toCollection(TreeSet::new));
  }

  private static Class<?> topLevelClassOf(Class<?> testClass) {
    var enclosing = testClass.getEnclosingClass();
    return enclosing == null ? testClass : topLevelClassOf(enclosing);
  }
}
