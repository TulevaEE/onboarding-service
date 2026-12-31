package ee.tuleva.onboarding.testsupport;

import java.util.List;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

public final class ApplicationYaml {

  private ApplicationYaml() {}

  public static ApplicationContextRunner startedAs(String profile, Class<?> configuration) {
    return new ApplicationContextRunner()
        .withUserConfiguration(configuration)
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withPropertyValues(
            "spring.config.location=classpath:/application.yml",
            "spring.profiles.active=" + profile);
  }

  public static List<String> without(String assignment, List<String> assignments) {
    return assignments.stream().filter(other -> !other.equals(assignment)).toList();
  }

  public static List<String> blank(String assignment, List<String> assignments) {
    var blank = assignment.substring(0, assignment.indexOf('=') + 1);
    return assignments.stream().map(other -> other.equals(assignment) ? blank : other).toList();
  }
}
