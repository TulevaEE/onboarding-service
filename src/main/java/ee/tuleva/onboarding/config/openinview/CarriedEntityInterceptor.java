package ee.tuleva.onboarding.config.openinview;

import static ee.tuleva.onboarding.config.openinview.OpenInViewRelianceKind.LAZY_LOAD_IN_LATER_TRANSACTION;
import static ee.tuleva.onboarding.config.openinview.OpenInViewRelianceKind.LAZY_LOAD_OUTSIDE_TRANSACTION;
import static ee.tuleva.onboarding.config.openinview.SessionEntities.initializedTarget;

import java.util.Objects;
import java.util.function.Function;
import org.hibernate.Interceptor;
import org.hibernate.Transaction;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.type.Type;
import org.jspecify.annotations.Nullable;

class CarriedEntityInterceptor implements Interceptor {

  private final OpenInViewRelianceRecorder recorder;
  private final TransactionProvenance provenance = new TransactionProvenance();
  private final UnsavedChanges unsavedChanges;
  private @Nullable OpenInViewSession openInView;

  CarriedEntityInterceptor(OpenInViewRelianceRecorder recorder) {
    this.recorder = recorder;
    this.unsavedChanges = new UnsavedChanges(recorder);
  }

  @Override
  public void afterTransactionBegin(Transaction began) {
    recorder.safely(
        "transaction begin",
        () -> {
          if (identifiedOpenInView() != null) {
            provenance.transactionBegan();
          }
        });
  }

  @Override
  public boolean onFlushDirty(
      Object entity,
      Object id,
      Object[] currentState,
      Object[] previousState,
      String[] propertyNames,
      Type[] types) {
    recorder.safely("entity flush", () -> entityFlushed(entity));
    return false;
  }

  @Override
  public void onCollectionRecreate(Object collection, Object key) {
    collectionFlushed(collection);
  }

  @Override
  public void onCollectionRemove(Object collection, Object key) {
    collectionFlushed(collection);
  }

  @Override
  public void onCollectionUpdate(Object collection, Object key) {
    collectionFlushed(collection);
  }

  void proxyInitializing(SharedSessionContractImplementor source, String entityName, Object id) {
    recorder.safely(
        "proxy initialization",
        () -> lazyLoading(source, entities -> entities.keyOf(entityName, id), entityName));
  }

  void collectionInitializing(
      SharedSessionContractImplementor source,
      PersistentCollection<?> collection,
      CollectionPersister persister) {
    recorder.safely(
        "collection initialization",
        () -> {
          if (persister.isLazy() && !collection.wasInitialized()) {
            lazyLoading(
                source, entities -> entities.keyOf(collection.getOwner()), persister.getRole());
          }
        });
  }

  void retrieving(String entityName, Object id) {
    recorder.safely(
        "retrieval",
        () -> {
          var entities = entitiesInTransaction();
          if (entities == null) {
            return;
          }
          var key = entities.keyOf(entityName, id);
          var existing = entities.managedEntity(key);
          if (existing == null) {
            provenance.obtained(key);
          } else if (entities.isChangedSinceLoaded(existing)) {
            provenance.foundChanged(key);
          } else {
            provenance.obtained(key);
            reachReferences(entities, existing);
          }
        });
  }

  void loaded(Object entity) {
    recorder.safely("load", () -> obtained(entity));
  }

  void mergedByCascade(Object original, @Nullable Object result) {
    recorder.safely(
        "cascaded merge",
        () -> {
          if (result != null && result != initializedTarget(original)) {
            obtained(result);
          }
        });
  }

  void refreshed(@Nullable Object entity) {
    recorder.safely("refresh", () -> obtained(entity));
  }

  void saved(@Nullable Object entity) {
    recorder.safely(
        "merge",
        () -> {
          var entities = entitiesInTransaction();
          var key = entities == null ? null : entities.keyOf(entity);
          if (key != null && !provenance.wasFoundChanged(key)) {
            obtained(entity);
            unsavedChanges.saved(key);
          }
        });
  }

  void persisting(@Nullable Object entity) {
    recorder.safely(
        "persist",
        () -> {
          var entities = entitiesInTransaction();
          if (entities != null && entity != null && entities.isNew(entity)) {
            provenance.created(entity);
          }
        });
  }

  private void obtained(@Nullable Object entity) {
    var entities = entitiesInTransaction();
    if (entities == null || entity == null) {
      return;
    }
    provenance.obtained(entities.keyOf(entity));
    var target = initializedTarget(entity);
    if (target != null) {
      reachReferences(entities, target);
    }
  }

  private void entityFlushed(Object entity) {
    var entities = entitiesInTransaction();
    if (entities == null) {
      return;
    }
    var key = provenance.carriedKey(entities, entity);
    if (key != null && entities.isChangedSinceLoaded(entity)) {
      unsavedChanges.flushed(key, key.getEntityName());
    }
  }

  private void collectionFlushed(Object collection) {
    recorder.safely(
        "collection flush",
        () -> {
          var entities = entitiesInTransaction();
          if (entities == null || !(collection instanceof PersistentCollection<?> flushed)) {
            return;
          }
          var key = provenance.carriedKey(entities, flushed.getOwner());
          if (key != null) {
            unsavedChanges.flushed(
                key, Objects.requireNonNullElse(flushed.getRole(), key.getEntityName()));
          }
        });
  }

  private void lazyLoading(
      SharedSessionContractImplementor source,
      Function<SessionEntities, @Nullable EntityKey> keyOfLoaded,
      String loaded) {
    var entities = entitiesInTransaction();
    if (entities != null) {
      var key = keyOfLoaded.apply(entities);
      if (key != null && provenance.isCarriedOutOfReach(entities, key)) {
        recorder.record(LAZY_LOAD_IN_LATER_TRANSACTION, loaded);
      }
    } else if (!source.isTransactionInProgress() && identifiedOpenInView() != null) {
      recorder.record(LAZY_LOAD_OUTSIDE_TRANSACTION, loaded);
    }
  }

  private void reachReferences(SessionEntities entities, Object entity) {
    entities.references(entity).forEach(reference -> provenance.reached(entities.keyOf(reference)));
  }

  private @Nullable SessionEntities entitiesInTransaction() {
    var current = openInView;
    return current != null && current.inTransaction() ? current.entities() : null;
  }

  private @Nullable OpenInViewSession identifiedOpenInView() {
    if (openInView == null) {
      openInView = OpenInViewSession.heldAcrossTransactionsWith(this).orElse(null);
      if (openInView != null) {
        openInView.entities().session().getEventListenerManager().addListener(unsavedChanges);
      }
    }
    return openInView;
  }
}
