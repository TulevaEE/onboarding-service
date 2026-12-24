package ee.tuleva.onboarding.investment.transaction.export;

import java.time.Instant;

public record FileStamp(Instant madeAt, int packageNumber) {

  static final int FIRST_PACKAGE = 1;

  public FileStamp {
    if (packageNumber < FIRST_PACKAGE) {
      throw new IllegalArgumentException(
          "A day's packages are numbered from one: packageNumber=" + packageNumber);
    }
  }

  public static FileStamp firstPackage(Instant madeAt) {
    return new FileStamp(madeAt, FIRST_PACKAGE);
  }

  String suffix() {
    return packageNumber == FIRST_PACKAGE ? "" : "_" + packageNumber;
  }
}
