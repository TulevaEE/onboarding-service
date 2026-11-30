package ee.tuleva.onboarding.investment.epis.parser;

import static java.util.Collections.disjoint;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

final class SeparatorEvidence {

  private static final char PERIOD = '.';
  private static final char COMMA = ',';
  private static final Pattern PERIOD_GROUPED = Pattern.compile("\\d{1,3}(?:\\.\\d{3})+");
  private static final Pattern COMMA_GROUPED = Pattern.compile("\\d{1,3}(?:,\\d{3})+");

  private final Set<Character> decimals = new TreeSet<>();
  private final Set<Character> groupings = new TreeSet<>();
  private final Set<Character> loneAmbiguous = new TreeSet<>();

  void add(String number) {
    String digits = unsigned(number);
    int lastPeriod = digits.lastIndexOf(PERIOD);
    int lastComma = digits.lastIndexOf(COMMA);
    if (lastPeriod >= 0 && lastComma >= 0) {
      addMixed(digits, lastPeriod > lastComma ? PERIOD : COMMA);
    } else if (lastPeriod >= 0 || lastComma >= 0) {
      addSingleKind(digits, lastPeriod >= 0 ? PERIOD : COMMA);
    }
  }

  @Nullable Character decimalSeparator() {
    requireConsistent();
    if (!decimals.isEmpty()) {
      return decimals.iterator().next();
    }
    if (!groupings.isEmpty()) {
      return other(groupings.iterator().next());
    }
    return loneSeparator();
  }

  private void requireConsistent() {
    if (decimals.size() > 1 || groupings.size() > 1 || !disjoint(decimals, groupings)) {
      throw new IllegalArgumentException(
          "EPIS numbers use contradictory separators: decimalSeparators="
              + decimals
              + ", groupingSeparators="
              + groupings);
    }
  }

  private @Nullable Character loneSeparator() {
    if (loneAmbiguous.size() > 1) {
      throw new IllegalArgumentException(
          "EPIS numbers do not show which separator is the decimal one: loneSeparators="
              + loneAmbiguous);
    }
    return loneAmbiguous.isEmpty() ? null : loneAmbiguous.iterator().next();
  }

  static boolean hasSeparator(String number) {
    return number.indexOf(PERIOD) >= 0 || number.indexOf(COMMA) >= 0;
  }

  static boolean isGrouped(String digits, char grouping) {
    return (grouping == PERIOD ? PERIOD_GROUPED : COMMA_GROUPED).matcher(digits).matches();
  }

  static char other(char separator) {
    return separator == PERIOD ? COMMA : PERIOD;
  }

  static String unsigned(String number) {
    return number.startsWith("-") ? number.substring(1) : number;
  }

  private void addMixed(String digits, char decimal) {
    char grouping = other(decimal);
    String integerPart = digits.substring(0, digits.lastIndexOf(decimal));
    if (isGrouped(integerPart, grouping)) {
      decimals.add(decimal);
      groupings.add(grouping);
    }
  }

  private void addSingleKind(String digits, char separator) {
    if (digits.indexOf(separator) != digits.lastIndexOf(separator)) {
      if (isGrouped(digits, separator)) {
        groupings.add(separator);
      }
      return;
    }
    int at = digits.indexOf(separator);
    String integerPart = digits.substring(0, at);
    boolean cannotBeGrouping =
        digits.length() - at - 1 != 3 || integerPart.length() > 3 || integerPart.startsWith("0");
    (cannotBeGrouping ? decimals : loneAmbiguous).add(separator);
  }
}
