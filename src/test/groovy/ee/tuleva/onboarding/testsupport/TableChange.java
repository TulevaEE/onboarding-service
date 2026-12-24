package ee.tuleva.onboarding.testsupport;

import java.util.List;

record TableChange(String table, List<List<String>> added, List<List<String>> removed) {

  boolean isLeftover() {
    return !added.isEmpty() || !removed.isEmpty();
  }
}
