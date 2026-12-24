package ee.tuleva.onboarding.config.openinview;

import static org.hibernate.event.spi.EventType.INIT_COLLECTION;
import static org.hibernate.event.spi.EventType.LOAD;
import static org.hibernate.event.spi.EventType.MERGE;
import static org.hibernate.event.spi.EventType.PERSIST;
import static org.hibernate.event.spi.EventType.PERSIST_ONFLUSH;
import static org.hibernate.event.spi.EventType.POST_LOAD;
import static org.hibernate.event.spi.EventType.REFRESH;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;

class OpenInViewEventsIntegrator implements Integrator {

  @Override
  public void integrate(
      Metadata metadata,
      BootstrapContext bootstrapContext,
      SessionFactoryImplementor sessionFactory) {
    var events = new CarriedEntityEvents();
    var listeners = sessionFactory.getEventListenerRegistry();
    listeners.prependListeners(LOAD, events);
    listeners.prependListeners(PERSIST, events);
    listeners.prependListeners(PERSIST_ONFLUSH, events);
    listeners.prependListeners(INIT_COLLECTION, events);
    listeners.appendListeners(POST_LOAD, events);
    listeners.appendListeners(MERGE, events);
    listeners.appendListeners(REFRESH, events);
  }
}
