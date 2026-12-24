package ee.tuleva.onboarding.investment.jobrun;

import static java.lang.reflect.Modifier.isFinal;
import static java.lang.reflect.Modifier.isPrivate;
import static java.lang.reflect.Modifier.isStatic;
import static java.util.Arrays.stream;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.ClassUtils;

class EveryScheduledInvestmentJobIsRecordedTest {

  private static final String INVESTMENT = "ee.tuleva.onboarding.investment";

  @Test
  void everyScheduledInvestmentJobButTheTriggerPollerIsRecorded() {
    var pointcut = new AspectJExpressionPointcut();
    pointcut.setExpression(JobRunRecordingAspect.EVERY_SCHEDULED_INVESTMENT_JOB);

    var jobs = scheduledInvestmentJobs();
    var unrecorded =
        jobs.stream()
            .filter(job -> !(pointcut.matches(job, job.getDeclaringClass()) && proxyable(job)))
            .map(job -> job.getDeclaringClass().getSimpleName() + "." + job.getName())
            .toList();

    assertThat(jobs).hasSizeGreaterThan(30);
    assertThat(unrecorded).containsExactly("JobTriggerPoller.poll");
  }

  private static boolean proxyable(Method job) {
    return !isPrivate(job.getModifiers())
        && !isFinal(job.getModifiers())
        && !isStatic(job.getModifiers())
        && !isFinal(job.getDeclaringClass().getModifiers());
  }

  private static List<Method> scheduledInvestmentJobs() {
    var scanner =
        new ClassPathScanningCandidateComponentProvider(false) {
          @Override
          protected boolean isCandidateComponent(MetadataReader reader) {
            return reader.getAnnotationMetadata().hasAnnotatedMethods(Scheduled.class.getName());
          }
        };
    return scanner.findCandidateComponents(INVESTMENT).stream()
        .map(BeanDefinition::getBeanClassName)
        .map(name -> ClassUtils.resolveClassName(name, null))
        .flatMap(type -> stream(type.getDeclaredMethods()))
        .filter(method -> method.isAnnotationPresent(Scheduled.class))
        .toList();
  }
}
