package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static java.util.stream.Collectors.toCollection;

import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OrderRouter {

  private final InstrumentReferenceService instrumentReferenceService;

  OrderRoute routeOf(FundTransactionInput input, String isin) {
    InstrumentType instrumentType = instrumentTypeOf(input, isin);
    return new OrderRoute(instrumentType, venueOf(input, isin, instrumentType));
  }

  private InstrumentType instrumentTypeOf(FundTransactionInput input, String isin) {
    InstrumentType modelType = input.instrumentTypes().get(isin);
    if (modelType != null) {
      return modelType;
    }
    return instrumentReferenceService
        .findByIsin(isin)
        .map(InstrumentReference::getInstrumentType)
        .map(InstrumentType::valueOf)
        .orElseThrow(
            () ->
                new TransactionBatchRefusedException(
                    ("Instrument has no type in the fund's model or the instrument reference:"
                            + " fund=%s, isin=%s")
                        .formatted(input.fund().name(), isin)));
  }

  private static OrderVenue venueOf(
      FundTransactionInput input, String isin, InstrumentType instrumentType) {
    OrderVenue modelVenue = input.orderVenues().get(isin);
    if (modelVenue != null) {
      return modelVenue;
    }
    if (instrumentType == FUND) {
      return OrderVenue.SEB;
    }
    SortedSet<OrderVenue> etfVenues = venuesOfTheModelsEtfs(input);
    if (etfVenues.size() != 1) {
      throw new TransactionBatchRefusedException(
          ("ETF has no venue in the fund's model and the model's ETFs trade on no single venue,"
                  + " name one with a venue override: fund=%s, isin=%s, modelEtfVenues=%s")
              .formatted(input.fund().name(), isin, etfVenues));
    }
    return etfVenues.first();
  }

  private static SortedSet<OrderVenue> venuesOfTheModelsEtfs(FundTransactionInput input) {
    return input.instrumentTypes().entrySet().stream()
        .filter(entry -> entry.getValue() == ETF)
        .map(entry -> input.orderVenues().get(entry.getKey()))
        .filter(Objects::nonNull)
        .collect(toCollection(TreeSet::new));
  }

  record OrderRoute(InstrumentType instrumentType, OrderVenue venue) {}
}
