package ee.tuleva.onboarding.investment.epis.parser;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public final class EpisNumberFormat {

  private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:[.,]\\d+)*");
  private static final Pattern DATE = Pattern.compile("\\d{1,2}\\.\\d{1,2}\\.\\d{4}");

  private final @Nullable Character decimalSeparator;

  private EpisNumberFormat(@Nullable Character decimalSeparator) {
    this.decimalSeparator = decimalSeparator;
  }

  static EpisNumberFormat of(Collection<String> values) {
    SeparatorEvidence evidence = new SeparatorEvidence();
    values.stream()
        .map(EpisNumberFormat::cleaned)
        .filter(EpisNumberFormat::isNumberNotDate)
        .forEach(evidence::add);
    return new EpisNumberFormat(evidence.decimalSeparator());
  }

  public @Nullable BigDecimal parse(@Nullable String value) {
    if (value == null) {
      return null;
    }
    String cleaned = cleaned(value);
    if (cleaned.isEmpty()) {
      return null;
    }
    if (!NUMBER.matcher(cleaned).matches()) {
      throw new IllegalArgumentException("Unparseable EPIS number: value=" + value);
    }
    return new BigDecimal(plain(cleaned));
  }

  private String plain(String number) {
    Optional<Character> separator = SeparatorEvidence.separatorOf(number);
    if (separator.isEmpty()) {
      return number;
    }
    if (decimalSeparator == null || separator.get() != decimalSeparator.charValue()) {
      throw new IllegalArgumentException(
          "EPIS number uses a separator the report's other numbers do not: value="
              + number
              + ", decimalSeparator="
              + decimalSeparator);
    }
    return number.replace(separator.get(), '.');
  }

  private static String cleaned(String value) {
    return value.replace("%", "").replaceAll("[\\p{Zs}\\s]", "");
  }

  private static boolean isNumberNotDate(String value) {
    return NUMBER.matcher(value).matches() && !DATE.matcher(value).matches();
  }
}
