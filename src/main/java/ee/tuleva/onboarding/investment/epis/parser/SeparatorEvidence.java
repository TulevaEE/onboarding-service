package ee.tuleva.onboarding.investment.epis.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

final class SeparatorEvidence {

  private static final char PERIOD = '.';
  private static final char COMMA = ',';
  private static final int AMBIGUOUS_EXAMPLES = 5;

  private final Set<Character> separators = new TreeSet<>();
  private final Set<Character> decimals = new TreeSet<>();
  private final List<String> ambiguous = new ArrayList<>();

  void add(String number) {
    String digits = unsigned(number);
    separatorOf(digits)
        .ifPresent(
            separator -> {
              separators.add(separator);
              if (cannotBeThousands(digits, separator)) {
                decimals.add(separator);
              } else {
                ambiguous.add(number);
              }
            });
  }

  @Nullable Character decimalSeparator() {
    if (separators.size() > 1) {
      throw new IllegalArgumentException(
          "EPIS numbers use contradictory separators: separators=" + separators);
    }
    if (separators.isEmpty()) {
      return null;
    }
    if (decimals.isEmpty()) {
      throw new IllegalArgumentException(
          "EPIS numbers do not show which separator is the decimal one: values="
              + ambiguous.stream().limit(AMBIGUOUS_EXAMPLES).toList());
    }
    return decimals.iterator().next();
  }

  static Optional<Character> separatorOf(String number) {
    boolean hasPeriod = number.indexOf(PERIOD) >= 0;
    boolean hasComma = number.indexOf(COMMA) >= 0;
    if (!hasPeriod && !hasComma) {
      return Optional.empty();
    }
    char separator = hasPeriod ? PERIOD : COMMA;
    if ((hasPeriod && hasComma) || number.indexOf(separator) != number.lastIndexOf(separator)) {
      throw new IllegalArgumentException(
          "EPIS numbers group thousands, which EPIS reports do not: value=" + number);
    }
    return Optional.of(separator);
  }

  private static boolean cannotBeThousands(String digits, char separator) {
    int at = digits.indexOf(separator);
    String integerPart = digits.substring(0, at);
    return digits.length() - at - 1 != 3 || integerPart.length() > 3 || integerPart.startsWith("0");
  }

  private static String unsigned(String number) {
    return number.startsWith("-") ? number.substring(1) : number;
  }
}
