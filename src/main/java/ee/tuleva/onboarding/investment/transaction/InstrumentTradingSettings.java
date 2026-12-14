package ee.tuleva.onboarding.investment.transaction;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.config.InstrumentTradingException;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class InstrumentTradingSettings {

  private final InstrumentReferenceRepository instruments;
  private final InstrumentTradingExceptions exceptions;

  public Optional<InstrumentType> knownTypeOf(String isin) {
    return instruments.findByIsin(isin).flatMap(InstrumentTradingSettings::typeOf);
  }

  Settings of(Collection<String> modelIsins, Collection<String> heldIsins, LocalDate asOf) {
    Map<String, InstrumentTradingException> inForce = exceptions.inForceOn(asOf);
    List<Setting> settings =
        Stream.concat(
                modelIsins.stream()
                    .distinct()
                    .map(isin -> settingOf(instrumentOf(isin), inForce.get(isin))),
                heldIsins.stream()
                    .distinct()
                    .filter(isin -> !modelIsins.contains(isin))
                    .flatMap(isin -> typedInstrument(isin).stream())
                    .map(instrument -> settingOf(instrument, inForce.get(instrument.getIsin()))))
            .toList();
    return new Settings(
        settings.stream().collect(toMap(Setting::isin, Setting::type)),
        settings.stream().collect(toMap(Setting::isin, Setting::orderVenue)),
        settings.stream().filter(Setting::sellsFast).map(Setting::isin).collect(toSet()));
  }

  List<Setting> ofEveryActiveInstrument(LocalDate asOf) {
    Map<String, InstrumentTradingException> inForce = exceptions.inForceOn(asOf);
    return instruments.findAllByOrderByIdAsc().stream()
        .filter(InstrumentReference::isActive)
        .filter(instrument -> typeOf(instrument).isPresent())
        .map(instrument -> settingOf(instrument, inForce.get(instrument.getIsin())))
        .toList();
  }

  private Optional<InstrumentReference> typedInstrument(String isin) {
    return instruments.findByIsin(isin).filter(instrument -> typeOf(instrument).isPresent());
  }

  private InstrumentReference instrumentOf(String isin) {
    return instruments
        .findByIsin(isin)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Instrument not in instrument_reference, trade prep cannot pick its venue:"
                        + " isin="
                        + isin));
  }

  private static Setting settingOf(
      InstrumentReference instrument, @Nullable InstrumentTradingException exception) {
    InstrumentType type =
        typeOf(instrument)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "Instrument has no ETF or FUND type in instrument_reference, trade prep"
                            + " cannot pick its venue: isin="
                            + instrument.getIsin()
                            + ", instrumentType="
                            + instrument.getInstrumentType()));
    var defaults = type.tradingDefaults();
    OrderVenue venue =
        exception == null || exception.orderVenue() == null
            ? defaults.orderVenue()
            : OrderVenue.valueOf(exception.orderVenue());
    FastSell fastSell =
        exception == null || exception.fastSell() == null
            ? defaults.fastSell()
            : FastSell.of(exception.fastSell());
    return new Setting(
        instrument.getIsin(), instrument.getDisplayName(), type, venue, fastSell, exception);
  }

  private static Optional<InstrumentType> typeOf(InstrumentReference instrument) {
    String type = instrument.getInstrumentType();
    return Arrays.stream(InstrumentType.values())
        .filter(known -> known.name().equals(type))
        .findFirst();
  }

  enum FastSell {
    FAST_SELL,
    NO_FAST_SELL;

    static FastSell of(boolean sellsFast) {
      return sellsFast ? FAST_SELL : NO_FAST_SELL;
    }
  }

  record Setting(
      String isin,
      String name,
      InstrumentType type,
      OrderVenue orderVenue,
      FastSell fastSell,
      @Nullable InstrumentTradingException exception) {

    boolean sellsFast() {
      return fastSell == FastSell.FAST_SELL;
    }
  }

  record Settings(
      Map<String, InstrumentType> types, Map<String, OrderVenue> venues, Set<String> fastSell) {}
}
