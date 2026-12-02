package ee.tuleva.onboarding.investment.jobrun;

import static ch.qos.logback.classic.Level.ERROR;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.UnsynchronizedAppenderBase;

public class JobRunErrorAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {

  @Override
  protected void append(ILoggingEvent event) {
    IThrowableProxy error = event.getThrowableProxy();
    if (error != null && event.getLevel().isGreaterOrEqual(ERROR)) {
      ErrorsLoggedDuringJobRuns.logged(summaryOf(error));
    }
  }

  private static String summaryOf(IThrowableProxy error) {
    return error.getMessage() == null
        ? error.getClassName()
        : error.getClassName() + ": " + error.getMessage();
  }
}
