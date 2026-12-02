package ee.tuleva.onboarding.testsupport;

import javax.sql.DataSource;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

public class SpringSessionCleanupListener implements TestExecutionListener, Ordered {

  @Override
  public int getOrder() {
    return Ordered.LOWEST_PRECEDENCE;
  }

  @Override
  public void afterTestClass(TestContext testContext) {
    if (!testContext.hasApplicationContext()) {
      return;
    }
    var context = testContext.getApplicationContext();
    if (context.getBeanNamesForType(JdbcIndexedSessionRepository.class, false, false).length > 0) {
      JdbcClient.create(context.getBean(DataSource.class))
          .sql("DELETE FROM spring_session")
          .update();
    }
  }
}
