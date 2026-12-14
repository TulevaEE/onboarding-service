package ee.tuleva.onboarding.aml.sanctions;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

public class ScreeningThroughAmlService implements Condition {

  private static final String SWITCH = "aml-service.screening.enabled";

  @Override
  public boolean matches(final ConditionContext context, final AnnotatedTypeMetadata metadata) {
    return throughAmlService(context.getEnvironment());
  }

  public static boolean throughAmlService(final Environment environment) {
    return !environment.matchesProfiles("dev | staging")
        && "true".equalsIgnoreCase(environment.getProperty(SWITCH));
  }
}
