package ee.tuleva.onboarding.config.jsoncolumn;

import static ee.tuleva.onboarding.config.jsoncolumn.JsonColumnChanges.withoutUnchangedJson;

import org.hibernate.event.internal.DefaultFlushEntityEventListener;
import org.hibernate.event.spi.FlushEntityEvent;

class JsonAwareFlushEntityEventListener extends DefaultFlushEntityEventListener {

  @Override
  protected void dirtyCheck(FlushEntityEvent event) {
    super.dirtyCheck(event);
    var dirty = event.getDirtyProperties();
    var entry = event.getEntityEntry();
    var loaded = entry.getLoadedState();
    if (dirty != null && loaded != null) {
      event.setDirtyProperties(
          withoutUnchangedJson(
              dirty, event.getPropertyValues(), loaded, entry.getPersister().getPropertyTypes()));
    }
  }
}
