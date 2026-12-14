package ee.tuleva.onboarding.testsupport;

import static java.time.ZoneOffset.UTC;
import static java.util.Locale.Category.DISPLAY;
import static java.util.Locale.Category.FORMAT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.junit.platform.engine.TestDescriptor.Type.CONTAINER;
import static org.junit.platform.engine.TestDescriptor.Type.TEST;
import static org.junit.platform.engine.TestExecutionResult.successful;

import ee.tuleva.onboarding.time.ClockHolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.platform.engine.TestDescriptor.Type;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestIdentifier;
import org.slf4j.MDC;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class GlobalStateLeftoverListenerTest {

  private static final Clock CLOCK_AT_START = ClockHolder.clock();
  private static final Locale LOCALE_AT_START = Locale.getDefault();
  private static final Locale FORMAT_LOCALE_AT_START = Locale.getDefault(FORMAT);
  private static final Locale DISPLAY_LOCALE_AT_START = Locale.getDefault(DISPLAY);
  private static final TimeZone TIME_ZONE_AT_START = TimeZone.getDefault();
  private static final UniqueId ENGINE = UniqueId.forEngine("engine");

  @TempDir Path reports;

  private Path report;
  private GlobalStateLeftoverListener listener;

  @BeforeEach
  void createListener() {
    report = reports.resolve("worker-1.jsonl");
    listener = new GlobalStateLeftoverListener(report);
  }

  @AfterEach
  void restoreGlobalState() {
    ClockHolder.setClock(CLOCK_AT_START);
    LocaleContextHolder.resetLocaleContext();
    SecurityContextHolder.clearContext();
    RequestContextHolder.resetRequestAttributes();
    MDC.clear();
    Locale.setDefault(LOCALE_AT_START);
    Locale.setDefault(FORMAT, FORMAT_LOCALE_AT_START);
    Locale.setDefault(DISPLAY, DISPLAY_LOCALE_AT_START);
    TimeZone.setDefault(TIME_ZONE_AT_START);
  }

  record GlobalStateChange(String name, Runnable change, BooleanSupplier restored) {}

  static final List<Arguments> GLOBAL_STATE_CHANGES =
      List.of(
          globalStateChange(
              "ClockHolder",
              () -> ClockHolder.setClock(Clock.fixed(Instant.parse("2020-01-01T00:00:00Z"), UTC)),
              () -> ClockHolder.clock().equals(CLOCK_AT_START)),
          globalStateChange(
              "LocaleContextHolder",
              () -> LocaleContextHolder.setLocale(Locale.GERMANY),
              () -> LocaleContextHolder.getLocaleContext() == null),
          globalStateChange(
              "SecurityContextHolder",
              () ->
                  SecurityContextHolder.getContext()
                      .setAuthentication(new TestingAuthenticationToken("someone", "secret")),
              () -> SecurityContextHolder.getContext().getAuthentication() == null),
          globalStateChange(
              "RequestContextHolder",
              () ->
                  RequestContextHolder.setRequestAttributes(
                      new ServletRequestAttributes(new MockHttpServletRequest())),
              () -> RequestContextHolder.getRequestAttributes() == null),
          globalStateChange(
              "MDC",
              () -> MDC.put("userId", "123"),
              () -> MDC.getCopyOfContextMap() == null || MDC.getCopyOfContextMap().isEmpty()),
          globalStateChange(
              "Locale.getDefault",
              () -> Locale.setDefault(Locale.JAPAN),
              () -> Locale.getDefault().equals(LOCALE_AT_START)),
          globalStateChange(
              "Locale.getDefault",
              () -> Locale.setDefault(FORMAT, Locale.JAPAN),
              () -> Locale.getDefault(FORMAT).equals(FORMAT_LOCALE_AT_START)),
          globalStateChange(
              "TimeZone.getDefault",
              () -> TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland")),
              () -> TimeZone.getDefault().equals(TIME_ZONE_AT_START)));

  private static Arguments globalStateChange(
      String name, Runnable change, BooleanSupplier restored) {
    return arguments(named(name, new GlobalStateChange(name, change, restored)));
  }

  @ParameterizedTest
  @FieldSource("GLOBAL_STATE_CHANGES")
  void reportsAndRestoresGlobalStateATestClassLeftChanged(GlobalStateChange globalStateChange)
      throws IOException {
    var testClass =
        container(ENGINE.append("class", "LeakingSpec"), ClassSource.from("LeakingSpec"));
    listener.executionStarted(testClass);
    globalStateChange.change().run();

    listener.executionFinished(testClass, successful());

    assertThat(globalStateChange.restored().getAsBoolean()).isTrue();
    assertThat(Files.readAllLines(report))
        .containsExactly(
            "{\"testClass\":\"LeakingSpec\",\"leaks\":[\"" + globalStateChange.name() + "\"]}");
  }

  @Test
  void reportsATestClassThatLeftNothingChangedWithNoLeaks() throws IOException {
    var testClass = container(ENGINE.append("class", "TidySpec"), ClassSource.from("TidySpec"));
    listener.executionStarted(testClass);

    listener.executionFinished(testClass, successful());

    assertThat(Files.readAllLines(report))
        .containsExactly("{\"testClass\":\"TidySpec\",\"leaks\":[]}");
  }

  @Test
  void keepsTheFormatAndDisplayLocalesTheJvmStartedWithWhenTheyDifferFromTheDefault()
      throws IOException {
    Locale.setDefault(FORMAT, Locale.GERMANY);
    Locale.setDefault(DISPLAY, Locale.FRANCE);
    var listenerOfThisJvm = new GlobalStateLeftoverListener(report);
    var testClass = container(ENGINE.append("class", "TidySpec"), ClassSource.from("TidySpec"));
    listenerOfThisJvm.executionStarted(testClass);

    listenerOfThisJvm.executionFinished(testClass, successful());

    assertThat(List.of(Locale.getDefault(FORMAT), Locale.getDefault(DISPLAY)))
        .containsExactly(Locale.GERMANY, Locale.FRANCE);
    assertThat(Files.readAllLines(report))
        .containsExactly("{\"testClass\":\"TidySpec\",\"leaks\":[]}");
  }

  @Test
  void leavesStateAloneWhenANestedClassFinishesInsideItsOuterTestClass() {
    var outer = ENGINE.append("class", "OuterTest");
    var outerClass = container(outer, ClassSource.from("OuterTest"));
    var nestedClass =
        container(outer.append("nested-class", "Inner"), ClassSource.from("OuterTest$Inner"));
    listener.executionStarted(outerClass);
    LocaleContextHolder.setLocale(Locale.GERMANY);
    listener.executionStarted(nestedClass);

    listener.executionFinished(nestedClass, successful());

    assertThat(LocaleContextHolder.getLocale()).isEqualTo(Locale.GERMANY);
    assertThat(report).doesNotExist();
  }

  @Test
  void leavesStateAloneWhenATestMethodFinishes() {
    var testClass = ENGINE.append("class", "SomeTest");
    var testMethod =
        test(testClass.append("method", "someTest()"), MethodSource.from("SomeTest", "someTest"));
    listener.executionStarted(container(testClass, ClassSource.from("SomeTest")));
    LocaleContextHolder.setLocale(Locale.GERMANY);
    listener.executionStarted(testMethod);

    listener.executionFinished(testMethod, successful());

    assertThat(LocaleContextHolder.getLocale()).isEqualTo(Locale.GERMANY);
    assertThat(report).doesNotExist();
  }

  @Test
  void restoresGlobalStateWithoutAReportOutsideGradle() {
    var listenerOutsideGradle = GlobalStateLeftoverListener.withoutReport();
    var testClass =
        container(ENGINE.append("class", "LeakingSpec"), ClassSource.from("LeakingSpec"));
    listenerOutsideGradle.executionStarted(testClass);
    LocaleContextHolder.setLocale(Locale.GERMANY);

    listenerOutsideGradle.executionFinished(testClass, successful());

    assertThat(LocaleContextHolder.getLocaleContext()).isNull();
    assertThat(List.of(reports.toFile().list())).isEmpty();
  }

  private static TestIdentifier container(UniqueId uniqueId, TestSource source) {
    return TestIdentifier.from(descriptor(uniqueId, source, CONTAINER));
  }

  private static TestIdentifier test(UniqueId uniqueId, TestSource source) {
    return TestIdentifier.from(descriptor(uniqueId, source, TEST));
  }

  private static AbstractTestDescriptor descriptor(
      UniqueId uniqueId, TestSource source, Type type) {
    return withParent(
        new AbstractTestDescriptor(uniqueId, uniqueId.getLastSegment().getValue(), source) {
          @Override
          public Type getType() {
            return type;
          }
        });
  }

  private static AbstractTestDescriptor descriptor(UniqueId uniqueId) {
    return withParent(
        new AbstractTestDescriptor(uniqueId, uniqueId.getLastSegment().getValue()) {
          @Override
          public Type getType() {
            return CONTAINER;
          }
        });
  }

  private static AbstractTestDescriptor withParent(AbstractTestDescriptor descriptor) {
    var uniqueId = descriptor.getUniqueId();
    if (uniqueId.getSegments().size() > 1) {
      descriptor.setParent(descriptor(uniqueId.removeLastSegment()));
    }
    return descriptor;
  }
}
