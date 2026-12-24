package ee.tuleva.onboarding.investment.transaction.export;

import ee.tuleva.onboarding.investment.transaction.TransactionBatchRefusedException;
import java.util.Map;
import java.util.Optional;

record InstrumentDisplayNames(Map<String, String> byIsin) {

  String of(String isin) {
    return Optional.ofNullable(byIsin.get(isin))
        .orElseThrow(
            () ->
                new TransactionBatchRefusedException(
                    "Instrument has no display name in instrument_reference, so its broker file"
                        + " cannot name it: add it there first: isin="
                        + isin));
  }
}
