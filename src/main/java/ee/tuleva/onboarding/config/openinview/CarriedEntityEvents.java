package ee.tuleva.onboarding.config.openinview;

import static org.hibernate.event.spi.LoadEventListener.GET;
import static org.hibernate.event.spi.LoadEventListener.IMMEDIATE_LOAD;
import static org.hibernate.event.spi.LoadEventListener.LOAD;

import java.util.Optional;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.spi.InitializeCollectionEvent;
import org.hibernate.event.spi.InitializeCollectionEventListener;
import org.hibernate.event.spi.LoadEvent;
import org.hibernate.event.spi.LoadEventListener;
import org.hibernate.event.spi.MergeContext;
import org.hibernate.event.spi.MergeEvent;
import org.hibernate.event.spi.MergeEventListener;
import org.hibernate.event.spi.PersistContext;
import org.hibernate.event.spi.PersistEvent;
import org.hibernate.event.spi.PersistEventListener;
import org.hibernate.event.spi.PostLoadEvent;
import org.hibernate.event.spi.PostLoadEventListener;
import org.hibernate.event.spi.RefreshContext;
import org.hibernate.event.spi.RefreshEvent;
import org.hibernate.event.spi.RefreshEventListener;
import org.jspecify.annotations.Nullable;

class CarriedEntityEvents
    implements LoadEventListener,
        PostLoadEventListener,
        InitializeCollectionEventListener,
        MergeEventListener,
        PersistEventListener,
        RefreshEventListener {

  @Override
  public void onLoad(LoadEvent event, LoadType loadType) {
    var session = event.getSession();
    interceptorOf(session)
        .ifPresent(
            interceptor -> {
              if (loadType == IMMEDIATE_LOAD) {
                interceptor.proxyInitializing(
                    session, event.getEntityClassName(), event.getEntityId());
              } else if (loadType == GET || loadType == LOAD) {
                interceptor.retrieving(event.getEntityClassName(), event.getEntityId());
              }
            });
  }

  @Override
  public void onPostLoad(PostLoadEvent event) {
    interceptorOf(event.getSession())
        .ifPresent(interceptor -> interceptor.loaded(event.getEntity()));
  }

  @Override
  public void onInitializeCollection(InitializeCollectionEvent event) {
    var session = event.getSession();
    interceptorOf(session)
        .ifPresent(
            interceptor ->
                interceptor.collectionInitializing(
                    session, event.getCollection(), event.getCollectionPersister()));
  }

  @Override
  public void onMerge(MergeEvent event) {
    saved(event.getSession(), event.getResult());
  }

  @Override
  public void onMerge(MergeEvent event, MergeContext copiedAlready) {
    interceptorOf(event.getSession())
        .ifPresent(
            interceptor -> interceptor.mergedByCascade(event.getOriginal(), event.getResult()));
  }

  @Override
  public void onRefresh(RefreshEvent event) {
    refreshed(event.getSession(), event.getObject());
  }

  @Override
  public void onRefresh(RefreshEvent event, RefreshContext refreshedAlready) {
    refreshed(event.getSession(), event.getObject());
  }

  @Override
  public void onPersist(PersistEvent event) {
    persisting(event.getSession(), event.getObject());
  }

  @Override
  public void onPersist(PersistEvent event, PersistContext createdAlready) {
    persisting(event.getSession(), event.getObject());
  }

  private void saved(SharedSessionContractImplementor session, @Nullable Object entity) {
    interceptorOf(session).ifPresent(interceptor -> interceptor.saved(entity));
  }

  private void refreshed(SharedSessionContractImplementor session, @Nullable Object entity) {
    interceptorOf(session).ifPresent(interceptor -> interceptor.refreshed(entity));
  }

  private void persisting(SharedSessionContractImplementor session, @Nullable Object entity) {
    interceptorOf(session).ifPresent(interceptor -> interceptor.persisting(entity));
  }

  private Optional<CarriedEntityInterceptor> interceptorOf(
      SharedSessionContractImplementor session) {
    return session.getInterceptor() instanceof CarriedEntityInterceptor interceptor
        ? Optional.of(interceptor)
        : Optional.empty();
  }
}
