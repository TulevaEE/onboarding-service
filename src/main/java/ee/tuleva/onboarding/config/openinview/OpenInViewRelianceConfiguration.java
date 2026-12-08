package ee.tuleva.onboarding.config.openinview;

import static org.hibernate.cfg.AvailableSettings.SESSION_SCOPED_INTERCEPTOR;
import static org.hibernate.jpa.boot.spi.JpaSettings.INTEGRATOR_PROVIDER;

import java.util.List;
import java.util.function.Supplier;
import org.hibernate.Interceptor;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenInViewRelianceConfiguration {

  @Bean
  HibernatePropertiesCustomizer openInViewRelianceDetection(OpenInViewRelianceRecorder recorder) {
    Supplier<Interceptor> interceptorPerSession = () -> new CarriedEntityInterceptor(recorder);
    IntegratorProvider integrators = () -> List.of(new OpenInViewEventsIntegrator());
    return properties -> {
      properties.put(SESSION_SCOPED_INTERCEPTOR, interceptorPerSession);
      properties.put(INTEGRATOR_PROVIDER, integrators);
    };
  }
}
