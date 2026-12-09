package ee.tuleva.onboarding.config.jsoncolumn;

import static tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS;

import java.util.Arrays;
import org.hibernate.type.BasicType;
import org.hibernate.type.Type;
import org.hibernate.type.descriptor.java.spi.JsonJavaType;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class JsonColumnChanges {

  private static final JsonMapper JSON =
      JsonMapper.builder().enable(USE_BIG_DECIMAL_FOR_FLOATS).build();

  private JsonColumnChanges() {}

  public static int[] withoutUnchangedJson(
      int[] dirty, @Nullable Object[] current, @Nullable Object[] loaded, Type[] types) {
    return Arrays.stream(dirty)
        .filter(property -> !isSameJson(types[property], current[property], loaded[property]))
        .toArray();
  }

  private static boolean isSameJson(Type type, @Nullable Object current, @Nullable Object loaded) {
    return type instanceof BasicType<?> basic
        && basic.getJavaTypeDescriptor() instanceof JsonJavaType<?> json
        && isSameTree(asTree(json, current), asTree(json, loaded));
  }

  private static boolean isSameTree(@Nullable JsonNode current, @Nullable JsonNode loaded) {
    return current == null || loaded == null
        ? current == loaded
        : current.equals(JsonColumnChanges::compareNumbersByValue, loaded);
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
}
