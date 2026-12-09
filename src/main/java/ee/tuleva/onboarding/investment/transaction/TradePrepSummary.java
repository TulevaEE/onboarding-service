package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
record TradePrepSummary(
    LocalDate asOfDate,
    long version,
    List<FundReport> funds,
    Optional<String> startedBy,
    Optional<String> tradePageUrl) {

  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");
  private static final String DISTANCE_NAMED = "distance from model ";

  sealed interface FundReport {
    TulevaFund fund();
  }

  record Drafted(
      TulevaFund fund,
      TransactionMode mode,
      @Nullable SuggestedMode suggestedMode,
      List<TransactionOrder> orders,
      @Nullable ModelDistance distance,
      Optional<List<PreTradeFinding>> findings)
      implements FundReport {

    Stream<String> findingsOf(PreTradeSeverity severity) {
      return findings.orElse(List.of()).stream()
          .filter(finding -> finding.is(severity))
          .map(finding -> fund.getCode() + " " + finding.check().code() + ": " + finding.text());
    }
  }

  record NoTrades(TulevaFund fund, ModeSuggestion suggestion) implements FundReport {}

  record Stopped(TulevaFund fund) implements FundReport {}

  record Failed(TulevaFund fund, @Nullable String reason) implements FundReport {}

  boolean hasAnythingToReport() {
    return hasAnythingReady() || funds.stream().anyMatch(Failed.class::isInstance);
  }

  private boolean hasAnythingReady() {
    return funds.stream().anyMatch(fund -> fund instanceof Drafted || fund instanceof NoTrades);
  }

  String text() {
    return hasAnythingReady() ? readyText() : failedText();
  }

  private String failedText() {
    return Stream.of(
            Stream.of(
                "Trades %s · calculation failed, nothing is ready".formatted(asOfDate.format(DAY))),
            funds.stream().map(report -> line(report, "")),
            Stream.of(inputs()),
            startedBy.stream().map(name -> "Started by: " + name))
        .flatMap(lines -> lines)
        .collect(joining("\n"));
  }

  private String readyText() {
    int firstDistance =
        IntStream.range(0, funds.size())
            .filter(index -> funds.get(index) instanceof Drafted drafted && showsDistance(drafted))
            .findFirst()
            .orElse(-1);
    return Stream.of(
            Stream.of("Trades %s · version %d is ready".formatted(asOfDate.format(DAY), version)),
            IntStream.range(0, funds.size())
                .mapToObj(
                    index -> line(funds.get(index), index == firstDistance ? DISTANCE_NAMED : "")),
            Stream.of(inputs() + " " + checks()),
            startedBy.stream().map(name -> "Started by: " + name),
            tradePageUrl.stream()
                .filter(url -> !url.isBlank())
                .map(url -> "Open the confirmation page: " + url))
        .flatMap(lines -> lines)
        .collect(joining("\n"));
  }

  private static String line(FundReport report, String distancePrefix) {
    String code = report.fund().getCode();
    return switch (report) {
      case Drafted drafted -> code + " " + drafted(drafted, distancePrefix);
      case NoTrades noTrades -> code + " · no trades: " + noTrades.suggestion().reason();
      case Stopped ignored -> code + " · not calculated: inputs missing";
      case Failed failed -> code + " · calculation failed" + reasonOf(failed);
    };
  }

  private static String reasonOf(Failed failed) {
    return failed.reason() == null ? "" : ": " + failed.reason();
  }

  private static String drafted(Drafted drafted, String distancePrefix) {
    String mode = modeLabel(drafted);
    if (drafted.orders().isEmpty()) {
      return mode + " · no trades";
    }
    List<String> parts = new ArrayList<>();
    parts.add(mode);
    parts.add(drafted.orders().size() == 1 ? "1 order" : drafted.orders().size() + " orders");
    parts.add("≈ " + EuroText.of(amount(drafted.orders())));
    ModelDistance distance = drafted.distance();
    if (distance != null) {
      parts.add(distancePrefix + distance.describe());
    }
    return String.join(" · ", parts);
  }

  private static boolean showsDistance(Drafted drafted) {
    return !drafted.orders().isEmpty() && drafted.distance() != null;
  }

  private static String modeLabel(Drafted drafted) {
    SuggestedMode chosen = SuggestedMode.of(drafted.mode());
    SuggestedMode suggested = drafted.suggestedMode();
    if (suggested == null) {
      return chosen.label() + " (no suggestion: it could not be made)";
    }
    if (suggested == chosen) {
      return chosen.label();
    }
    return chosen.label() + " (suggested " + suggested.label() + ")";
  }

  private static BigDecimal amount(List<TransactionOrder> orders) {
    return orders.stream()
        .map(TransactionOrder::getOrderAmount)
        .filter(Objects::nonNull)
        .map(BigDecimal::abs)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private String inputs() {
    List<String> stopped = codesOf(funds.stream().filter(Stopped.class::isInstance));
    if (stopped.isEmpty()) {
      return "Inputs: all present.";
    }
    return "Inputs: missing for %s (see the message above).".formatted(String.join(", ", stopped));
  }

  private String checks() {
    List<String> errors = drafted().flatMap(drafted -> drafted.findingsOf(ERROR)).toList();
    List<String> warnings = drafted().flatMap(drafted -> drafted.findingsOf(WARNING)).toList();
    List<String> notRecorded = codesOf(drafted().filter(drafted -> drafted.findings().isEmpty()));
    String checks =
        "Checks: %s, %s."
            .formatted(
                counted(errors, "error", "no errors"), counted(warnings, "warning", "no warnings"));
    if (notRecorded.isEmpty()) {
      return checks;
    }
    return checks + " Not recorded for " + String.join(", ", notRecorded) + ".";
  }

  private Stream<Drafted> drafted() {
    return funds.stream().filter(Drafted.class::isInstance).map(Drafted.class::cast);
  }

  private static List<String> codesOf(Stream<? extends FundReport> reports) {
    return reports.map(report -> report.fund().getCode()).toList();
  }

  private static String counted(List<String> items, String noun, String none) {
    if (items.isEmpty()) {
      return none;
    }
    return items.size()
        + " "
        + (items.size() == 1 ? noun : noun + "s")
        + items.stream().collect(joining("; ", " (", ")"));
  }
}
