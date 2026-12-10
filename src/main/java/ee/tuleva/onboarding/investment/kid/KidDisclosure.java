package ee.tuleva.onboarding.investment.kid;

import java.time.LocalDate;
import java.util.List;

record KidDisclosure(
    String document,
    LocalDate disclosedFrom,
    List<PrintedScenario> scenarios,
    List<DisclosedCost> costs) {

  KidDisclosure {
    scenarios = List.copyOf(scenarios);
    costs = List.copyOf(costs);
  }
}
