package ee.tuleva.onboarding.config.openinview;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static java.util.stream.Collectors.toUnmodifiableSet;
import static org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE;

import jakarta.servlet.Filter;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Component
class OpenInViewRelianceRecorder {

  private static final String OUR_CODE = "ee.tuleva.onboarding.";
  private static final int LOCATION_FRAMES = 3;
  private static final Set<Class<?>> DETECTOR_CLASSES =
      Set.of(
          OpenInViewRelianceRecorder.class,
          CarriedEntityInterceptor.class,
          CarriedEntityEvents.class,
          OpenInViewSession.class,
          SessionEntities.class,
          TransactionProvenance.class,
          UnsavedChanges.class);

  private final Map<Sighting, OpenInViewReliance> recorded = new ConcurrentHashMap<>();
  private final Set<CheckFailure> failures = ConcurrentHashMap.newKeySet();

  private record Sighting(OpenInViewRelianceKind kind, String entity, @Nullable String endpoint) {}

  private record CheckFailure(String check, Class<? extends Throwable> type) {}

  void record(OpenInViewRelianceKind kind, String qualifiedEntity) {
    try {
      var reliance = sighting(kind, qualifiedEntity);
      if (reliance != null) {
        report(reliance);
      }
    } catch (RuntimeException | LinkageError failure) {
      checkFailed("record", failure);
    }
  }

  @Nullable OpenInViewReliance sighting(OpenInViewRelianceKind kind, String qualifiedEntity) {
    var entity = withoutPackage(qualifiedEntity);
    var endpoint = currentEndpoint();
    if (recorded.containsKey(new Sighting(kind, entity, endpoint))) {
      return null;
    }
    return new OpenInViewReliance(kind, entity, endpoint, callerLocation());
  }

  void report(OpenInViewReliance reliance) {
    var sighting = new Sighting(reliance.kind(), reliance.entity(), reliance.endpoint());
    if (recorded.putIfAbsent(sighting, reliance) == null) {
      log.warn(
          "Request relies on open-in-view: kind={}, entity={}, endpoint={}, location={}",
          reliance.kind(),
          reliance.entity(),
          reliance.endpoint(),
          reliance.location());
    }
  }

  void safely(String check, Runnable work) {
    try {
      work.run();
    } catch (RuntimeException | LinkageError failure) {
      checkFailed(check, failure);
    }
  }

  Set<OpenInViewReliance> recorded() {
    return Set.copyOf(recorded.values());
  }

  Set<String> failedChecks() {
    return failures.stream().map(CheckFailure::check).collect(toUnmodifiableSet());
  }

  private void checkFailed(String check, Throwable failure) {
    if (failures.add(new CheckFailure(check, failure.getClass()))) {
      log.warn("Open-in-view reliance check could not run: check={}", check, failure);
    }
  }

  private static @Nullable String currentEndpoint() {
    if (RequestContextHolder.getRequestAttributes()
        instanceof ServletRequestAttributes attributes) {
      var request = attributes.getRequest();
      var pattern = request.getAttribute(BEST_MATCHING_PATTERN_ATTRIBUTE);
      return pattern == null ? null : request.getMethod() + " " + pattern;
    }
    return null;
  }

  private static @Nullable String callerLocation() {
    var frames =
        StackWalker.getInstance(RETAIN_CLASS_REFERENCE)
            .walk(
                stack ->
                    stack
                        .filter(OpenInViewRelianceRecorder::isApplicationCode)
                        .limit(LOCATION_FRAMES)
                        .map(OpenInViewRelianceRecorder::describe)
                        .toList());
    return frames.isEmpty() ? null : String.join(" < ", frames);
  }

  private static boolean isApplicationCode(StackWalker.StackFrame frame) {
    var className = frame.getClassName();
    return className.startsWith(OUR_CODE)
        && !DETECTOR_CLASSES.contains(frame.getDeclaringClass())
        && !Filter.class.isAssignableFrom(frame.getDeclaringClass())
        && !className.contains("$HibernateProxy")
        && !className.contains("$$SpringCGLIB$$");
  }

  private static String describe(StackWalker.StackFrame frame) {
    return frame.getClassName().substring(OUR_CODE.length())
        + "."
        + frame.getMethodName()
        + ":"
        + frame.getLineNumber();
  }

  private static String withoutPackage(String qualifiedName) {
    var parts = qualifiedName.split("\\.");
    var firstTypeName =
        IntStream.range(0, parts.length)
            .filter(part -> !parts[part].isEmpty() && Character.isUpperCase(parts[part].charAt(0)))
            .findFirst()
            .orElse(0);
    return String.join(".", Arrays.copyOfRange(parts, firstTypeName, parts.length));
  }
}
