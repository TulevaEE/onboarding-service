package ee.tuleva.onboarding.config.openinview;

import static org.hibernate.engine.spi.Status.DELETED;
import static org.hibernate.engine.spi.Status.GONE;
import static tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS;

import java.util.Arrays;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.hibernate.Interceptor;
import org.hibernate.TransientObjectException;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.type.BasicType;
import org.hibernate.type.Type;
import org.hibernate.type.descriptor.java.spi.JsonJavaType;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record SessionEntities(SessionImplementor session) {

  private static final JsonMapper JSON =
      JsonMapper.builder().enable(USE_BIG_DECIMAL_FOR_FLOATS).build();

  boolean isInterceptedBy(Interceptor interceptor) {
    return session.getInterceptor() == interceptor;
  }

  @Nullable EntityKey keyOf(@Nullable Object entity) {
    if (entity == null) {
      return null;
    }
    if (entity instanceof HibernateProxy proxy) {
      var lazy = proxy.getHibernateLazyInitializer();
      return keyOf(lazy.getEntityName(), lazy.getInternalIdentifier());
    }
    var entry = session.getPersistenceContextInternal().getEntry(entity);
    return entry == null ? null : entry.getEntityKey();
  }

  EntityKey keyOf(String entityName, Object id) {
    return session.generateEntityKey(
        id, session.getFactory().getMappingMetamodel().getEntityDescriptor(entityName));
  }

  @Nullable Object managedEntity(EntityKey key) {
    return session.getPersistenceContextInternal().getEntity(key);
  }

  boolean isNew(Object entity) {
    return !(entity instanceof HibernateProxy)
        && session.getPersistenceContextInternal().getEntry(entity) == null;
  }

  Stream<Object> references(Object entity) {
    var entry = session.getPersistenceContextInternal().getEntry(entity);
    if (entry == null) {
      return Stream.empty();
    }
    var persister = entry.getPersister();
    var values = persister.getValues(entity);
    var types = persister.getPropertyTypes();
    return IntStream.range(0, types.length)
        .filter(property -> types[property].isEntityType())
        .mapToObj(property -> values[property])
        .filter(Objects::nonNull);
  }

  boolean isDeleted(@Nullable Object entity) {
    var entry = entity == null ? null : session.getPersistenceContextInternal().getEntry(entity);
    return entry != null && (entry.getStatus() == DELETED || entry.getStatus() == GONE);
  }

  boolean isChangedSinceLoaded(Object entity) {
    var entry = session.getPersistenceContextInternal().getEntry(entity);
    if (entry == null || entry.getLoadedState() == null) {
      return false;
    }
    EntityPersister persister = entry.getPersister();
    var values = persister.getValues(entity);
    var loaded = entry.getLoadedState();
    try {
      var types = persister.getPropertyTypes();
      return hasChangedProperty(
              persister.findDirty(values, loaded, entity, session), values, loaded, types)
          || hasChangedCollection(values, loaded, types);
    } catch (TransientObjectException referencesAnUnsavedEntity) {
      return true;
    }
  }

  static @Nullable Object initializedTarget(Object entity) {
    if (entity instanceof HibernateProxy proxy) {
      var lazy = proxy.getHibernateLazyInitializer();
      return lazy.isUninitialized() ? null : lazy.getImplementation();
    }
    return entity;
  }

  private static boolean hasChangedProperty(
      int @Nullable [] dirty, Object[] values, Object[] loaded, Type[] types) {
    return dirty != null
        && Arrays.stream(dirty)
            .anyMatch(property -> !isSameJson(types[property], values[property], loaded[property]));
  }

  private static boolean isSameJson(Type type, @Nullable Object current, @Nullable Object loaded) {
    return type instanceof BasicType<?> basic
        && basic.getJavaTypeDescriptor() instanceof JsonJavaType<?> json
        && isSameTree(asTree(json, current), asTree(json, loaded));
  }

  private static boolean isSameTree(@Nullable JsonNode current, @Nullable JsonNode loaded) {
    return current == null || loaded == null
        ? current == loaded
        : current.equals(SessionEntities::compareNumbersByValue, loaded);
  }

  private static int compareNumbersByValue(JsonNode one, JsonNode another) {
    if (one.isNumber() && another.isNumber()) {
      return one.decimalValue().compareTo(another.decimalValue());
    }
    return one.equals(another) ? 0 : 1;
  }

  @SuppressWarnings("unchecked")
  private static <T> @Nullable JsonNode asTree(JsonJavaType<T> json, @Nullable Object value) {
    return value == null ? null : JSON.readTree(json.toString((T) value));
  }

  private boolean hasChangedCollection(Object[] values, Object[] loaded, Type[] types) {
    return IntStream.range(0, types.length)
        .anyMatch(
            property ->
                types[property].isCollectionType()
                    && isChangedCollection(values[property], loaded[property]));
  }

  private boolean isChangedCollection(@Nullable Object current, @Nullable Object loaded) {
    if (current != loaded) {
      return true;
    }
    if (!(current instanceof PersistentCollection<?> collection)) {
      return false;
    }
    if (collection.isDirty()) {
      return true;
    }
    var entry = session.getPersistenceContextInternal().getCollectionEntry(collection);
    var persister = entry == null ? null : entry.getLoadedPersister();
    return collection.wasInitialized()
        && persister != null
        && !collection.equalsSnapshot(persister);
  }
}
