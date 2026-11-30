package ee.tuleva.onboarding.investment.epis.parser;

import java.math.BigDecimal;
import java.util.Collection;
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
    try {
      return new BigDecimal(plain(cleaned));
    } catch (NumberFormatException e) {
      throw unparseable(value, e);
    }
  }

  private String plain(String cleaned) {
    if (!SeparatorEvidence.hasSeparator(cleaned)) {
      return cleaned;
    }
    char decimal = requireDecimalSeparator(cleaned);
    char grouping = SeparatorEvidence.other(decimal);
    int decimalAt = cleaned.lastIndexOf(decimal);
    if (decimalAt != cleaned.indexOf(decimal) || !isWellFormed(cleaned, decimalAt, grouping)) {
      throw unparseable(cleaned);
    }
    return cleaned.replace(String.valueOf(grouping), "").replace(decimal, '.');
  }

  private char requireDecimalSeparator(String cleaned) {
    if (decimalSeparator == null) {
      throw new IllegalArgumentException(
          "EPIS number has a separator the report's other numbers do not: value=" + cleaned);
    }
    return decimalSeparator;
  }

  private static boolean isWellFormed(String cleaned, int decimalAt, char grouping) {
    String integerPart = decimalAt < 0 ? cleaned : cleaned.substring(0, decimalAt);
    String fraction = decimalAt < 0 ? "" : cleaned.substring(decimalAt + 1);
    return fraction.indexOf(grouping) < 0
        && (integerPart.indexOf(grouping) < 0
            || SeparatorEvidence.isGrouped(SeparatorEvidence.unsigned(integerPart), grouping));
  }

  private static String cleaned(String value) {
    return value.replace("%", "").replaceAll("[\\s\\u00A0]", "");
  }

  private static boolean isNumberNotDate(String value) {
    return NUMBER.matcher(value).matches() && !DATE.matcher(value).matches();
  }

  private IllegalArgumentException unparseable(String value) {
    return new IllegalArgumentException(
        "Unparseable EPIS number: value=" + value + ", decimalSeparator=" + decimalSeparator);
  }

  private IllegalArgumentException unparseable(String value, NumberFormatException cause) {
    return new IllegalArgumentException(
        "Unparseable EPIS number: value=" + value + ", decimalSeparator=" + decimalSeparator,
        cause);
  }
}
