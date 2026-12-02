package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.validation.FundValueIntegrityReportFormatter.CHECK_MARK;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.FundValueIntegrityReportFormatter.CROSS_MARK;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.FundValueIntegrityReportFormatter.WARNING_MARK;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.CRITICAL;
import static ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueIntegrityThresholds;
import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Discrepancy;
import ee.tuleva.onboarding.comparisons.fundvalue.validation.IntegrityCheckResult.Severity;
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

  private static final int DATABASE_SCALE = 5;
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

  private record CrossProviderTolerances(
      BigDecimal fullPrecisionPercent,
      BigDecimal roundedPricePercent,
      BigDecimal deutscheBoerseRoundingAllowance) {}

  record InstrumentCheckResult(
      InstrumentReference instrument,
      Set<String> configuredSources,
      Set<String> sourcesWithData,
      List<StaleSource> staleSources,
      List<Discrepancy> crossProviderDiscrepancies) {

    boolean isSourceStale(String source) {
      return staleSources.stream().anyMatch(staleSource -> staleSource.source().equals(source));
    }

    boolean hasCriticalIssues() {
      return !staleSources.isEmpty()
          || crossProviderDiscrepancies.stream().anyMatch(d -> d.severity() == CRITICAL);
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
    CrossProviderTolerances tolerances = crossProviderTolerances(endDate);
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
                  staleSources(instrument, endDate, maxSourceLagWorkingDays),
                  crossProviderDiscrepancies(instrument, sources, tolerances));
            })
        .toList();
  }

  List<Discrepancy> checkCrossProviderIntegrity(
      InstrumentReference instrument, LocalDate startDate, LocalDate endDate) {
    return crossProviderDiscrepancies(
        instrument, loadSources(instrument, startDate, endDate), crossProviderTolerances(endDate));
  }

  private CrossProviderTolerances crossProviderTolerances(LocalDate asOf) {
    return new CrossProviderTolerances(
        thresholds.crossProviderTolerancePercent(asOf),
        thresholds.roundedPriceTolerancePercent(asOf),
        thresholds.deutscheBoerseRoundingAllowance(asOf));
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
            compared ->
                compareOnDate(instrument, date, anchor, compared, allSourceValues, tolerances))
        .flatMap(Optional::stream)
        .toList();
  }

  private Optional<Discrepancy> compareOnDate(
      InstrumentReference instrument,
      LocalDate date,
      SourceValues anchor,
      SourceValues compared,
      List<SourceValue> allSourceValues,
      CrossProviderTolerances tolerances) {
    int scale = Math.min(anchor.source().scale(), compared.source().scale());
    BigDecimal thresholdPercent =
        scale < DATABASE_SCALE
            ? tolerances.roundedPricePercent()
            : tolerances.fullPrecisionPercent();
    BigDecimal anchorValue = anchor.valueOn(date).setScale(scale, HALF_UP);
    BigDecimal comparedValue = compared.valueOn(date).setScale(scale, HALF_UP);
    BigDecimal percentageDiff = calculatePercentageDifference(anchorValue, comparedValue);
    BigDecimal difference = anchorValue.subtract(comparedValue).abs();
    BigDecimal allowance = roundingAllowance(anchor, compared, tolerances);
    if (percentageDiff.compareTo(thresholdPercent) <= 0 || difference.compareTo(allowance) <= 0) {
      return Optional.empty();
    }
    Severity severity = compared.source().name().equals("Yahoo") ? INFO : CRITICAL;
    return Optional.of(
        new Discrepancy(
            instrument.getDisplayName()
                + " ("
                + anchor.source().displayName()
                + " vs "
                + compared.source().displayName()
                + ")",
            date,
            anchorValue,
            comparedValue,
            difference,
            percentageDiff,
            severity,
            anchor.source().name() + " vs " + compared.source().name(),
            allSourceValues));
  }

  private BigDecimal roundingAllowance(
      SourceValues anchor, SourceValues compared, CrossProviderTolerances tolerances) {
    return anchor.source().isDeutscheBoerse() || compared.source().isDeutscheBoerse()
        ? tolerances.deutscheBoerseRoundingAllowance()
        : ZERO;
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
        .map(
            fundValue -> {
              long daysBehind = publicHolidays.countWorkingDaysBehind(fundValue.date(), endDate);
              String icon =
                  daysBehind == 0 ? CHECK_MARK : daysBehind == 1 ? WARNING_MARK : CROSS_MARK;
              return icon + " " + fundValue.date() + " " + fundValue.provider();
            })
        .orElse(CROSS_MARK + " no data");
  }

  private BigDecimal calculatePercentageDifference(
      BigDecimal anchorValue, BigDecimal comparedValue) {
    if (anchorValue.compareTo(ZERO) == 0) {
      return comparedValue.compareTo(ZERO) == 0 ? ZERO : new BigDecimal("100");
    }

    return anchorValue
        .subtract(comparedValue)
        .abs()
        .multiply(new BigDecimal("100"))
        .divide(anchorValue.abs(), 4, HALF_UP);
  }
}
