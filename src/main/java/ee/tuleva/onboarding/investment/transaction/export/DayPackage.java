package ee.tuleva.onboarding.investment.transaction.export;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record DayPackage(
    FileStamp stamp, @Nullable Long version, Map<OrderEmail, String> emailTexts) {

  private static final DateTimeFormatter DAY_AND_MONTH = DateTimeFormatter.ofPattern("dd.MM");

  public DayPackage {
    emailTexts = Map.copyOf(emailTexts);
  }

  public static DayPackage firstPackage(Instant madeAt) {
    return new DayPackage(FileStamp.firstPackage(madeAt), null, Map.of());
  }

  public int number() {
    return stamp.packageNumber();
  }

  SentLine sentLine() {
    return version == null ? SentLine.PER_EMAIL : SentLine.PER_PACKAGE_BY_THE_DASHBOARD;
  }

  @Nullable String line(LocalDate tradeDate) {
    boolean firstPackage = number() == FileStamp.FIRST_PACKAGE;
    if (firstPackage && version == null) {
      return null;
    }
    var line = new StringBuilder("Trades ").append(DAY_AND_MONTH.format(tradeDate));
    if (!firstPackage) {
      line.append(" · package ").append(number());
    }
    if (version != null) {
      line.append(" · version ").append(version);
    }
    return line.toString();
  }
}
