package ee.tuleva.onboarding.investment.kid;

enum ScenarioHistorySource {
  MONTHLY_CALCULATION,
  KID;

  String asTheTableNamesIt() {
    return switch (this) {
      case MONTHLY_CALCULATION -> "Kuuarvutus";
      case KID -> "Põhiteave";
    };
  }
}
