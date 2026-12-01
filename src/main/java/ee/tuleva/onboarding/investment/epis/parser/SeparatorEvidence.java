package ee.tuleva.onboarding.investment.epis.parser;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

final class SeparatorEvidence {

  private static final char PERIOD = '.';
  private static final char COMMA = ',';
  private static final Pattern GROUPED =
      Pattern.compile("\\d{1,3}(?:\\.\\d{3})+(?:,\\d+)?|\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?");

  private final Set<Character> separators = new TreeSet<>();

  void add(String number) {
    separatorOf(number).ifPresent(separators::add);
  }

  @Nullable Character decimalSeparator() {
    if (separators.size() > 1) {
      throw new IllegalArgumentException(
          "EPIS numbers use contradictory separators: separators=" + separators);
    }
    return separators.isEmpty() ? null : separators.iterator().next();
  }

  static Optional<Character> separatorOf(String number) {
    boolean hasPeriod = number.indexOf(PERIOD) >= 0;
    boolean hasComma = number.indexOf(COMMA) >= 0;
    if (!hasPeriod && !hasComma) {
      return Optional.empty();
    }
    char separator = hasPeriod ? PERIOD : COMMA;
    if ((hasPeriod && hasComma) || number.indexOf(separator) != number.lastIndexOf(separator)) {
      throw notASingleSeparator(number);
    }
    return Optional.of(separator);
  }

  private static IllegalArgumentException notASingleSeparator(String number) {
    String digits = number.startsWith("-") ? number.substring(1) : number;
    return new IllegalArgumentException(
        GROUPED.matcher(digits).matches()
            ? "EPIS numbers group thousands, which EPIS reports do not: value=" + number
            : "Unparseable EPIS number: value=" + number);
  }
}
