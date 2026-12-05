package ee.tuleva.onboarding.admin;

sealed interface VerifiedStatement permits StatedOperator, StatedMachine {

  String attribute();
}
