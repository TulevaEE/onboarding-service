package ee.tuleva.onboarding.investment.epis;

public enum R16Phase {
  IGNORE,
  VISIBLE,
  ACTIVE,
  BUFFERED;

  public boolean countsOutflow() {
    return switch (this) {
      case ACTIVE, BUFFERED -> true;
      case IGNORE, VISIBLE -> false;
    };
  }
}
