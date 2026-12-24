package ee.tuleva.onboarding.config;

import static org.springframework.core.Ordered.HIGHEST_PRECEDENCE;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableSchedulerLock(
    defaultLockAtMostFor = "10m",
    order = SchedulerLockConfiguration.TAKE_THE_LOCK_BEFORE_ANY_OTHER_ADVICE_RUNS)
@ConditionalOnProperty(name = "scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulerLockConfiguration {

  static final int TAKE_THE_LOCK_BEFORE_ANY_OTHER_ADVICE_RUNS = HIGHEST_PRECEDENCE;

  @Bean
  public LockProvider lockProvider(DataSource dataSource) {
    return new JdbcTemplateLockProvider(
        JdbcTemplateLockProvider.Configuration.builder()
            .withJdbcTemplate(new JdbcTemplate(dataSource))
            .usingDbTime()
            .build());
  }
}
