package ee.tuleva.onboarding.config.openinview;

import static ee.tuleva.onboarding.config.openinview.OpenInViewRelianceKind.CHANGE_SAVED_BY_LATER_TRANSACTION;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.hibernate.SessionEventListener;
import org.hibernate.engine.spi.EntityKey;

class UnsavedChanges implements SessionEventListener {

  private final transient OpenInViewRelianceRecorder recorder;
  private final transient Map<Change, OpenInViewReliance> flushedInTransaction = new HashMap<>();
  private final transient Map<Change, OpenInViewReliance> flushedWithoutSave = new HashMap<>();
  private final transient Set<EntityKey> savedInTransaction = new HashSet<>();

  private record Change(EntityKey key, String entity) {}

  UnsavedChanges(OpenInViewRelianceRecorder recorder) {
    this.recorder = recorder;
  }

  void flushed(EntityKey key, String entity) {
    var change = new Change(key, entity);
    if (flushedInTransaction.containsKey(change) || flushedWithoutSave.containsKey(change)) {
      return;
    }
    var sighting = recorder.sighting(CHANGE_SAVED_BY_LATER_TRANSACTION, entity);
    if (sighting != null) {
      flushedInTransaction.put(change, sighting);
    }
  }

  void saved(EntityKey key) {
    flushedInTransaction.keySet().removeIf(change -> change.key().equals(key));
    savedInTransaction.add(key);
  }

  @Override
  public void transactionCompletion(boolean successful) {
    recorder.safely(
        "transaction completion",
        () -> {
          if (successful) {
            flushedWithoutSave
                .keySet()
                .removeIf(change -> savedInTransaction.contains(change.key()));
            flushedWithoutSave.putAll(flushedInTransaction);
          }
          flushedInTransaction.clear();
          savedInTransaction.clear();
        });
  }

  @Override
  public void end() {
    recorder.safely(
        "session end",
        () -> {
          flushedWithoutSave.values().forEach(recorder::report);
          flushedWithoutSave.clear();
        });
  }
}
