package ee.tuleva.onboarding.config.jsoncolumn;

import static org.hibernate.event.spi.EventType.FLUSH_ENTITY;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;

public class JsonColumnDirtyCheckIntegrator implements Integrator {

  @Override
  public void integrate(
      Metadata metadata,
      BootstrapContext bootstrapContext,
      SessionFactoryImplementor sessionFactory) {
    sessionFactory
        .getEventListenerRegistry()
        .setListeners(FLUSH_ENTITY, new JsonAwareFlushEntityEventListener());
  }
}
