package ee.tuleva.onboarding.nudge;

@FunctionalInterface
public interface SavingsFundRefusals {

  boolean hasRefused(String personalCode);
}
