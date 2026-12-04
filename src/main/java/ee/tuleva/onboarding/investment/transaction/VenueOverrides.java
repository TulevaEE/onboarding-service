package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static java.util.stream.Collectors.toSet;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class VenueOverrides {

  private VenueOverrides() {}

  static FundTransactionInput appliedTo(FundTransactionInput input, List<VenueOverride> overrides) {
    if (overrides.isEmpty()) {
      return input;
    }
    Set<String> isins = overrides.stream().map(VenueOverride::isin).collect(toSet());
    if (isins.size() != overrides.size()) {
      throw new IllegalArgumentException(
          "Venue override names an instrument more than once: fund=%s, overrides=%s"
              .formatted(input.fund().name(), overrides));
    }
    input.requireInFund(isins, "Venue override");
    requireNoIndexFunds(input, isins);
    Map<String, OrderVenue> venues = new HashMap<>(input.orderVenues());
    overrides.forEach(override -> venues.put(override.isin(), override.venue()));
    return input.withOrderVenues(Map.copyOf(venues));
  }

  private static void requireNoIndexFunds(FundTransactionInput input, Set<String> isins) {
    List<String> indexFunds =
        isins.stream().filter(isin -> input.instrumentTypes().get(isin) == FUND).sorted().toList();
    if (!indexFunds.isEmpty()) {
      throw new IllegalArgumentException(
          "Index funds always go through SEB, their venue cannot be overridden: fund=%s, isins=%s"
              .formatted(input.fund().name(), indexFunds));
    }
  }
}
