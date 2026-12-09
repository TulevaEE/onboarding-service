package ee.tuleva.onboarding.testsupport;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.util.Locale.Category.DISPLAY;
import static java.util.Locale.Category.FORMAT;

import ee.tuleva.onboarding.time.ClockHolder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.slf4j.MDC;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import tools.jackson.databind.json.JsonMapper;

public class GlobalStateLeftoverListener implements TestExecutionListener {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Consumer<Finding> findings;
  private final List<GlobalState> globalState = globalStateAsItIsNow();
  private final Set<UniqueId> runningTestClasses = ConcurrentHashMap.newKeySet();

  public GlobalStateLeftoverListener() {
    this(findingsOfThisJvm());
  }

  GlobalStateLeftoverListener(Path report) {
    this(finding -> record(finding, report));
  }

  private GlobalStateLeftoverListener(Consumer<Finding> findings) {
    this.findings = findings;
  }

  static GlobalStateLeftoverListener withoutReport() {
    return new GlobalStateLeftoverListener(finding -> {});
  }

  private static Consumer<Finding> findingsOfThisJvm() {
    return Optional.ofNullable(System.getProperty("org.gradle.test.worker"))
        .map(worker -> Path.of("build/metrics/state-leftovers", "worker-" + worker + ".jsonl"))
        .<Consumer<Finding>>map(report -> finding -> record(finding, report))
        .orElse(finding -> {});
  }

  @Override
  public void executionStarted(TestIdentifier testIdentifier) {
    if (isTestClass(testIdentifier)) {
      runningTestClasses.add(testIdentifier.getUniqueIdObject());
    }
  }

  @Override
  public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult result) {
    if (!isTestClass(testIdentifier)) {
      return;
    }
    runningTestClasses.remove(testIdentifier.getUniqueIdObject());
    if (isNestedInARunningTestClass(testIdentifier)) {
      return;
    }
    var leaks = globalState.stream().filter(GlobalState::changed).map(GlobalState::name).toList();
    globalState.forEach(GlobalState::restore);
    findings.accept(new Finding(testClassName(testIdentifier), leaks));
  }

  private boolean isNestedInARunningTestClass(TestIdentifier testIdentifier) {
    return testIdentifier.getParentIdObject().filter(runningTestClasses::contains).isPresent();
  }

  private static boolean isTestClass(TestIdentifier testIdentifier) {
    return testIdentifier.isContainer()
        && testIdentifier.getSource().filter(ClassSource.class::isInstance).isPresent();
  }

  private static String testClassName(TestIdentifier testIdentifier) {
    return testIdentifier
        .getSource()
        .map(ClassSource.class::cast)
        .map(ClassSource::getClassName)
        .orElseThrow();
  }

  private static void record(Finding finding, Path report) {
    try {
      Files.createDirectories(report.getParent());
      Files.writeString(report, JSON.writeValueAsString(finding) + "\n", CREATE, APPEND);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static List<GlobalState> globalStateAsItIsNow() {
    var clock = ClockHolder.clock();
    var defaultLocales = DefaultLocales.now();
    var timeZone = TimeZone.getDefault();
    return List.of(
        new GlobalState(
            "ClockHolder",
            () -> !ClockHolder.clock().equals(clock),
            () -> ClockHolder.setClock(clock)),
        new GlobalState(
            "LocaleContextHolder",
            () -> LocaleContextHolder.getLocaleContext() != null,
            LocaleContextHolder::resetLocaleContext),
        new GlobalState(
            "SecurityContextHolder",
            () -> SecurityContextHolder.getContext().getAuthentication() != null,
            SecurityContextHolder::clearContext),
        new GlobalState(
            "RequestContextHolder",
            () -> RequestContextHolder.getRequestAttributes() != null,
            RequestContextHolder::resetRequestAttributes),
        new GlobalState("MDC", GlobalStateLeftoverListener::mdcHasEntries, MDC::clear),
        new GlobalState(
            "Locale.getDefault",
            () -> !DefaultLocales.now().equals(defaultLocales),
            defaultLocales::restore),
        new GlobalState(
            "TimeZone.getDefault",
            () -> !TimeZone.getDefault().equals(timeZone),
            () -> TimeZone.setDefault(timeZone)));
  }

  private static boolean mdcHasEntries() {
    Map<String, String> entries = MDC.getCopyOfContextMap();
    return entries != null && !entries.isEmpty();
  }

  record Finding(String testClass, List<String> leaks) {}

  private record DefaultLocales(Locale locale, Locale formatLocale, Locale displayLocale) {

    static DefaultLocales now() {
      return new DefaultLocales(
          Locale.getDefault(), Locale.getDefault(FORMAT), Locale.getDefault(DISPLAY));
    }

    void restore() {
      Locale.setDefault(locale);
      Locale.setDefault(FORMAT, formatLocale);
      Locale.setDefault(DISPLAY, displayLocale);
    }
  }

  private record GlobalState(String name, BooleanSupplier changedSinceStart, Runnable restorer) {

    boolean changed() {
      return changedSinceStart.getAsBoolean();
    }

    void restore() {
      restorer.run();
    }
  }
}
