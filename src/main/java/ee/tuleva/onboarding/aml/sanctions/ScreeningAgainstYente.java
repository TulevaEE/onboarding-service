package ee.tuleva.onboarding.aml.sanctions;

import static ee.tuleva.onboarding.aml.sanctions.ScreeningThroughAmlService.throughAmlService;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

class ScreeningAgainstYente implements Condition {

  @Override
  public boolean matches(final ConditionContext context, final AnnotatedTypeMetadata metadata) {
    return !throughAmlService(context.getEnvironment());
  }
}
