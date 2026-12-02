package ee.tuleva.onboarding.admin;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(OperatorStatementProperties.class)
class OperatorStatementConfiguration {

  @Bean
  FilterRegistrationBean<OperatorStatementFilter> operatorStatementFilter(
      OperatorStatementVerifier verifier) {
    var registration = new FilterRegistrationBean<>(new OperatorStatementFilter(verifier));
    registration.addUrlPatterns("/admin/*");
    return registration;
  }
}
