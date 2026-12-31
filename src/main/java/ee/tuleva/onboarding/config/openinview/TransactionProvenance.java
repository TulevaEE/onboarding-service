package ee.tuleva.onboarding.config.openinview;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.hibernate.engine.spi.EntityKey;
import org.jspecify.annotations.Nullable;

class TransactionProvenance {

  private static final int NO_TRANSACTION = 0;

  private final Map<EntityKey, Integer> obtainedIn = new HashMap<>();
  private final Map<EntityKey, Integer> reachedIn = new HashMap<>();
  private final Set<Object> createdInTransaction =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<EntityKey> foundChangedInTransaction = new HashSet<>();
  private int transaction = NO_TRANSACTION;

  void transactionBegan() {
    transaction++;
    createdInTransaction.clear();
    foundChangedInTransaction.clear();
  }

  void obtained(@Nullable EntityKey key) {
    if (key != null) {
      obtainedIn.put(key, transaction);
    }
  }

  void reached(@Nullable EntityKey key) {
    if (key != null) {
      reachedIn.put(key, transaction);
    }
  }

  void foundChanged(EntityKey key) {
    foundChangedInTransaction.add(key);
  }

  boolean wasFoundChanged(@Nullable EntityKey key) {
    return foundChangedInTransaction.contains(key);
  }

  void created(Object entity) {
    createdInTransaction.add(entity);
  }

  boolean isCarried(SessionEntities entities, EntityKey key) {
    obtainCreated(entities);
    return obtainedIn.getOrDefault(key, NO_TRANSACTION) != transaction;
  }

  @Nullable EntityKey carriedKey(SessionEntities entities, @Nullable Object entity) {
    if (entities.isDeleted(entity)) {
      return null;
    }
    var key = entities.keyOf(entity);
    return key != null && isCarried(entities, key) ? key : null;
  }

  boolean isCarriedOutOfReach(SessionEntities entities, EntityKey key) {
    return isCarried(entities, key) && reachedIn.getOrDefault(key, NO_TRANSACTION) != transaction;
  }

  private void obtainCreated(SessionEntities entities) {
    var stored =
        createdInTransaction.stream().filter(entity -> entities.keyOf(entity) != null).toList();
    stored.forEach(entity -> obtained(entities.keyOf(entity)));
    stored.forEach(createdInTransaction::remove);
  }
}
