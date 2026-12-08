package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.validation.FundValueIntegrityReportFormatter.CHECK_MARK;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.FundValueIntegrityReportFormatter.CROSS_MARK;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.FundValueIntegrityReportFormatter.WARNING_MARK;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.InstrumentSource.DATABASE_SCALE;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.CRITICAL;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueIntegrityThresholds;
import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.SourcedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Discrepancy;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.SourceValue;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.StaleSource;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class FundValueIntegrityChecker {

  private static final int MORNINGSTAR_SCALE = 2;
  private static final int EUFUND_SCALE = 3;
  private static final LocalDate CROSS_PROVIDER_CHECK_START_DATE = LocalDate.of(2026, 2, 11);

  private final FundValueRepository fundValueRepository;
  private final PriorityPriceProvider priorityPriceProvider;
  private final PublicHolidays publicHolidays;
  private final InstrumentReferenceService instrumentReferenceService;
  private final Clock clock;
  private final OperationsNotificationService notificationService;
  private final FundValueIntegrityThresholds thresholds;

  record InstrumentCheckResult(
      InstrumentReference instrument,
      Set<String> configuredSources,
      Set<String> sourcesWithData,
      Set<PriceSource> currentPriceSources,
      List<StaleSource> staleSources,
      List<Discrepancy> crossProviderDiscrepancies) {

    static final int SISEKORD_4_P_11_6_1_MINIMUM_PRICE_SOURCES = 2;

    static String tooFewPriceSourcesLines(List<InstrumentCheckResult> results) {
      return results.stream()
          .filter(InstrumentCheckResult::hasTooFewPriceSources)
          .map(InstrumentCheckResult::tooFewPriceSourcesLine)
          .collect(joining());
    }

    boolean isSourceStale(String source) {
      return staleSources.stream().anyMatch(staleSource -> staleSource.source().equals(source));
    }

    boolean hasCriticalIssues() {
      return hasTooFewPriceSources()
          || !staleSources.isEmpty()
          || crossProviderDiscrepancies.stream().anyMatch(d -> d.severity() == CRITICAL);
    }

    private boolean hasTooFewPriceSources() {
      return currentPriceSources.size() < SISEKORD_4_P_11_6_1_MINIMUM_PRICE_SOURCES;
    }

    private String tooFewPriceSourcesLine() {
      return ("  TOO FEW PRICE SOURCES: %s %s has current prices from %d of the %d sources it needs"
              + " (%s): add a source to the instrument or repair its feed%n")
          .formatted(
              instrument.getDisplayName(),
              instrument.getIsin(),
              currentPriceSources.size(),
              SISEKORD_4_P_11_6_1_MINIMUM_PRICE_SOURCES,
              currentPriceSources.isEmpty()
                  ? "none"
                  : currentPriceSources.stream()
                      .sorted()
                      .map(PriceSource::name)
                      .collect(joining(", ")));
    }
  }

  @Scheduled(cron = "0 30 * * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "FundValueIntegrityChecker_performIntegrityCheck",
      lockAtMostFor = "55m",
      lockAtLeastFor = "5m")
  public void performIntegrityCheck() {
    runIntegrityCheck(LocalDate.now(clock).minusDays(1));
  }

  public String runIntegrityCheck(LocalDate endDate) {
    LocalDate crossProviderStartDate =
        endDate.minusDays(30).isBefore(CROSS_PROVIDER_CHECK_START_DATE)
            ? CROSS_PROVIDER_CHECK_START_DATE
            : endDate.minusDays(30);

    List<InstrumentCheckResult> results = collectAllResults(crossProviderStartDate, endDate);
    String summary = buildSummary(crossProviderStartDate, endDate, results);
    logSummary(summary, results);
    notifyIfCritical(results);
    return summary;
  }

  private List<InstrumentCheckResult> collectAllResults(LocalDate startDate, LocalDate endDate) {
    int maxSourceLagWorkingDays = thresholds.maxSourceLagWorkingDays(endDate);
    CrossProviderTolerances tolerances = CrossProviderTolerances.asOf(thresholds, endDate);
    return instrumentReferenceService.activeInstruments().stream()
        .map(
            instrument -> {
              List<SourceValues> sources = loadSources(instrument, startDate, endDate);

              return new InstrumentCheckResult(
                  instrument,
                  instrumentSources(instrument).stream()
                      .map(InstrumentSource::name)
                      .collect(toSet()),
                  sources.stream().map(values -> values.source().name()).collect(toSet()),
                  currentPriceSources(instrument, endDate, maxSourceLagWorkingDays),
                  staleSources(instrument, endDate, maxSourceLagWorkingDays),
                  crossProviderDiscrepancies(instrument, sources, tolerances));
            })
        .toList();
  }

  List<Discrepancy> checkCrossProviderIntegrity(
      InstrumentReference instrument, LocalDate startDate, LocalDate endDate) {
    return crossProviderDiscrepancies(
        instrument,
        loadSources(instrument, startDate, endDate),
        CrossProviderTolerances.asOf(thresholds, endDate));
  }

  private List<InstrumentSource> instrumentSources(InstrumentReference instrument) {
    return PriorityPriceProvider.priceFeeds().stream()
        .flatMap(
            feed ->
                feed.storageKey().apply(instrument).stream()
                    .map(storageKey -> instrumentSource(feed.source(), storageKey)))
        .toList();
  }

  private InstrumentSource instrumentSource(PriceSource source, String storageKey) {
    return switch (source) {
      case BLACKROCK ->
          new InstrumentSource(source, "BlackRock", "BlackRock", storageKey, DATABASE_SCALE);
      case MORNINGSTAR ->
          new InstrumentSource(source, "Morningstar", "Morningstar", storageKey, MORNINGSTAR_SCALE);
      case EODHD ->
          new InstrumentSource(
              source,
              "EODHD",
              "EODHD",
              storageKey,
              storageKey.endsWith(".EUFUND") ? EUFUND_SCALE : DATABASE_SCALE);
      case DEUTSCHE_BOERSE ->
          new InstrumentSource(source, "Exchange", "Deutsche Börse", storageKey, DATABASE_SCALE);
      case EURONEXT ->
          new InstrumentSource(source, "Exchange", "Euronext", storageKey, DATABASE_SCALE);
      case YAHOO -> new InstrumentSource(source, "Yahoo", "Yahoo", storageKey, DATABASE_SCALE);
    };
  }

  private List<SourceValues> loadSources(
      InstrumentReference instrument, LocalDate startDate, LocalDate endDate) {
    return instrumentSources(instrument).stream()
        .map(
            source ->
                new SourceValues(
                    source,
                    convertToDateValueMap(
                        fundValueRepository.findValuesBetweenDates(
                            source.storageKey(), startDate, endDate))))
        .filter(sourceValues -> !sourceValues.valuesByDate().isEmpty())
        .toList();
  }

  private List<Discrepancy> crossProviderDiscrepancies(
      InstrumentReference instrument,
      List<SourceValues> sources,
      CrossProviderTolerances tolerances) {
    if (sources.size() < 2) {
      return List.of();
    }
    return allDates(sources).stream()
        .flatMap(date -> discrepanciesOnDate(instrument, sources, date, tolerances).stream())
        .toList();
  }

  private SortedSet<LocalDate> allDates(List<SourceValues> sources) {
    return sources.stream()
        .flatMap(source -> source.valuesByDate().keySet().stream())
        .collect(toCollection(TreeSet::new));
  }

  private List<Discrepancy> discrepanciesOnDate(
      InstrumentReference instrument,
      List<SourceValues> sources,
      LocalDate date,
      CrossProviderTolerances tolerances) {
    List<SourceValues> present =
        sources.stream().filter(source -> source.valuesByDate().containsKey(date)).toList();
    if (present.size() < 2) {
      return List.of();
    }
    List<SourceValue> allSourceValues =
        present.stream()
            .map(source -> new SourceValue(source.source().name(), source.valueOn(date)))
            .toList();
    SourceValues anchor = present.getFirst();
    return present.stream()
        .skip(1)
        .map(
            compared -> tolerances.discrepancy(instrument, date, anchor, compared, allSourceValues))
        .flatMap(Optional::stream)
        .toList();
  }

  private Set<PriceSource> currentPriceSources(
      InstrumentReference instrument, LocalDate endDate, int maxSourceLagWorkingDays) {
    return priorityPriceProvider.latestPublishedPrices(instrument, endDate).stream()
        .filter(
            price ->
                publicHolidays.countWorkingDaysBehind(price.fundValue().date(), endDate)
                    <= maxSourceLagWorkingDays)
        .map(SourcedPrice::source)
        .collect(toSet());
  }

  List<StaleSource> checkSourceFreshness(InstrumentReference instrument, LocalDate endDate) {
    return staleSources(instrument, endDate, thresholds.maxSourceLagWorkingDays(endDate));
  }

  private List<StaleSource> staleSources(
      InstrumentReference instrument, LocalDate endDate, int maxSourceLagWorkingDays) {
    return instrumentSources(instrument).stream()
        .map(source -> staleSourceFor(instrument, source, endDate, maxSourceLagWorkingDays))
        .flatMap(Optional::stream)
        .toList();
  }

  private Optional<StaleSource> staleSourceFor(
      InstrumentReference instrument,
      InstrumentSource source,
      LocalDate endDate,
      int maxSourceLagWorkingDays) {
    return fundValueRepository
        .findLastValueForFund(source.storageKey())
        .map(FundValue::date)
        .map(
            lastDate ->
                new StaleSource(
                    instrument.getDisplayName(),
                    source.name(),
                    source.storageKey(),
                    lastDate,
                    publicHolidays.countWorkingDaysBehind(lastDate, endDate)))
        .filter(staleSource -> staleSource.workingDaysBehind() > maxSourceLagWorkingDays);
  }

  private Map<LocalDate, BigDecimal> convertToDateValueMap(List<FundValue> fundValues) {
    return fundValues.stream()
        .collect(
            toMap(
                FundValue::date,
                FundValue::value,
                (existingValue, duplicateValue) -> existingValue));
  }

  String buildSummary(LocalDate startDate, LocalDate endDate, List<InstrumentCheckResult> results) {
    Map<InstrumentReference, String> lastPriceByInstrument =
        results.stream()
            .collect(
                toMap(
                    InstrumentCheckResult::instrument,
                    result -> formatLastPrice(result.instrument(), endDate)));
    return FundValueIntegrityReportFormatter.buildSummary(
        startDate, endDate, results, lastPriceByInstrument);
  }

  void notifyIfCritical(List<InstrumentCheckResult> results) {
    boolean hasCriticalIssues = results.stream().anyMatch(InstrumentCheckResult::hasCriticalIssues);
    if (!hasCriticalIssues) {
      return;
    }
    try {
      notificationService.sendMessage(
          FundValueIntegrityReportFormatter.buildCriticalAlert(results), INVESTMENT);
    } catch (Exception e) {
      log.error("Failed to send fund value integrity critical alert", e);
    }
  }

  private void logSummary(String summary, List<InstrumentCheckResult> results) {
    boolean hasCriticalIssues = results.stream().anyMatch(InstrumentCheckResult::hasCriticalIssues);
    if (hasCriticalIssues) {
      log.error("{}", summary);
    } else {
      log.info("{}", summary);
    }
  }

  private String formatLastPrice(InstrumentReference instrument, LocalDate endDate) {
    return priorityPriceProvider
        .resolve(instrument.getIsin(), endDate)
        .map(SourcedPrice::fundValue)
        .map(
            fundValue -> {
              long daysBehind = publicHolidays.countWorkingDaysBehind(fundValue.date(), endDate);
              String icon =
                  daysBehind == 0 ? CHECK_MARK : daysBehind == 1 ? WARNING_MARK : CROSS_MARK;
              return icon + " " + fundValue.date() + " " + fundValue.provider();
            })
        .orElse(CROSS_MARK + " no data");
  }
}
