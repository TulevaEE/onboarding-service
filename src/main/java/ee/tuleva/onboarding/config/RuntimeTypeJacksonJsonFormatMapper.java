package ee.tuleva.onboarding.config;

import static com.fasterxml.jackson.core.JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN;
import static com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS;
import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
import static com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Type;
import org.hibernate.type.format.AbstractJsonFormatMapper;
import org.hibernate.type.format.FormatMapperCreationContext;

/**
 * Fixes Hibernate's {@link org.hibernate.type.format.jackson.JacksonJsonFormatMapper} which
 * serializes using the declared field type, losing subclass fields for polymorphic types like
 * {@link ee.tuleva.onboarding.mandate.details.MandateDetails}.
 *
 * <p>This mapper uses {@code objectMapper.writeValueAsString(value)} (runtime type) instead of
 * {@code objectMapper.writerFor(declaredType).writeValueAsString(value)}.
 */
public class RuntimeTypeJacksonJsonFormatMapper extends AbstractJsonFormatMapper {

  private final ObjectMapper objectMapper;

  public RuntimeTypeJacksonJsonFormatMapper() {
    this.objectMapper = new ObjectMapper().findAndRegisterModules();
    this.objectMapper.disable(WRITE_DATES_AS_TIMESTAMPS);
    this.objectMapper.enable(WRITE_BIGDECIMAL_AS_PLAIN);
    this.objectMapper.enable(USE_BIG_DECIMAL_FOR_FLOATS);
    this.objectMapper.configure(STRIP_TRAILING_BIGDECIMAL_ZEROES, false);
  }

  public RuntimeTypeJacksonJsonFormatMapper(FormatMapperCreationContext context) {
    this();
  }

  @Override
  protected <T> T fromString(CharSequence charSequence, Type type) {
    try {
      String json = charSequence.toString();
      // H2 returns JSON columns double-wrapped: {"key":"val"} → "{\"key\":\"val\"}"
      if (json.startsWith("\"")) {
        json = objectMapper.readValue(json, String.class);
      }
      return objectMapper.readValue(json, objectMapper.constructType(type));
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Could not deserialize string to java type: " + type, e);
    }
  }

  @Override
  protected <T> String toString(T value, Type type) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Could not serialize object of java type: " + type, e);
    }
  }
}
