package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.RoundingMode.HALF_UP;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

record PevaRavaLimitNotice(
    PevaRavaLimitDates dates,
    PevaRavaReportUploads uploads,
    Map<TulevaFund, PevaRavaPaymentLimit> limits) {

  private static final List<TulevaFund> PEVA_RAVA_FUNDS = List.of(TUK75, TUK00);
  private static final String R17 = "R17";
  private static final String R21 = "R21";
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM.yyyy");

  PevaRavaLimitNotice withLimits(Map<TulevaFund, PevaRavaPaymentLimit> calculatedLimits) {
    return new PevaRavaLimitNotice(dates, uploads, calculatedLimits);
  }

  boolean reportsAreFresh() {
    return staleReports().isEmpty();
  }

  boolean limitsAreComplete() {
    return PEVA_RAVA_FUNDS.stream().allMatch(limits::containsKey);
  }

  String limitsMessage() {
    return Stream.of(
            Stream.of(
                "💶 SEB makselimiidid, täitmispäev %s (R17 %s, R21 %s)"
                    .formatted(
                        DATE.format(dates.executionDate()),
                        uploadState(uploads.r17UploadedOn()),
                        uploadState(uploads.r21UploadedOn()))),
            PEVA_RAVA_FUNDS.stream().map(this::fundLine),
            Stream.of(
                "Sea need limiidid mõlemale allkirjastajale hiljemalt %s."
                    .formatted(DAY.format(dates.deadline()))))
        .flatMap(identity())
        .collect(joining("\n"));
  }

  String staleReportsMessage() {
    List<String> stale = staleReports();
    return ("⚠️ SEB makselimiidid, täitmispäev %s: %s (vaja %s või hiljem)\n"
            + "Laadi värske %s. Limiidid peavad olema seatud hiljemalt %s.")
        .formatted(
            DATE.format(dates.executionDate()),
            staleReportStates(),
            DAY.format(dates.reportsFreshFrom()),
            String.join(" ja ", stale),
            DAY.format(dates.deadline()));
  }

  String executionDayMessage() {
    return ("💶 Täna on täitmispäev: PIK ja vahetuse neto makstakse kohe, kui maksenõue tuleb"
            + " (12–16). RAVA maksenõue tuleb 16–24, makse %s.\n%s")
        .formatted(DAY.format(dates.ravaPaymentDay()), limitsToCheck());
  }

  String ravaPaymentDayMessage() {
    return "💶 Täna makstakse RAVA (maksenõue tuli %s 16–24).\nPärast makset sea makselimiidid tagasi."
        .formatted(DAY.format(dates.executionDate()));
  }

  private String fundLine(TulevaFund fund) {
    return Optional.ofNullable(limits.get(fund))
        .map(
            limit ->
                "%s: päeva- ja kuulimiit %s %s € (%s PIK ja vahetus %s €, %s RAVA %s €)"
                    .formatted(
                        fund.getCode(),
                        MONTH.format(dates.executionDate()),
                        euros(limit.limit()),
                        DAY.format(dates.executionDate()),
                        euros(limit.executionDayOutflow()),
                        DAY.format(dates.ravaPaymentDay()),
                        euros(limit.nextDayOutflow())))
        .orElseGet(() -> noLimitLine(fund));
  }

  private static String noLimitLine(TulevaFund fund) {
    return "%s: R17-s ega R21-s pole selle fondi ridu, limiiti ei saa arvutada"
        .formatted(fund.getCode());
  }

  private String limitsToCheck() {
    if (!reportsAreFresh()) {
      return "Kontrolli, et makselimiidid on seatud. Limiite siin pole: %s (vaja %s või hiljem)."
          .formatted(staleReportStates(), DAY.format(dates.reportsFreshFrom()));
    }
    return Stream.concat(
            Stream.of(figuresToCheck()),
            PEVA_RAVA_FUNDS.stream()
                .filter(fund -> !limits.containsKey(fund))
                .map(PevaRavaLimitNotice::noLimitLine))
        .collect(joining("\n"));
  }

  private String figuresToCheck() {
    String figures =
        PEVA_RAVA_FUNDS.stream()
            .flatMap(
                fund ->
                    Optional.ofNullable(limits.get(fund))
                        .map(limit -> fund.getCode() + " " + euros(limit.limit()) + " €")
                        .stream())
            .collect(joining(", "));
    return figures.isEmpty()
        ? "Kontrolli, et makselimiidid on seatud."
        : "Kontrolli, et makselimiidid on vähemalt: " + figures + ".";
  }

  private String staleReportStates() {
    return staleReports().stream()
        .map(report -> report + " " + uploadState(uploadedOn(report)))
        .collect(joining(", "));
  }

  private List<String> staleReports() {
    return Stream.of(R17, R21).filter(report -> !isFresh(uploadedOn(report))).toList();
  }

  private @Nullable LocalDate uploadedOn(String report) {
    return R17.equals(report) ? uploads.r17UploadedOn() : uploads.r21UploadedOn();
  }

  private boolean isFresh(@Nullable LocalDate uploadedOn) {
    return uploadedOn != null && !uploadedOn.isBefore(dates.reportsFreshFrom());
  }

  private static String uploadState(@Nullable LocalDate uploadedOn) {
    return uploadedOn == null ? "puudub" : "laaditud " + DAY.format(uploadedOn);
  }

  private static String euros(BigDecimal amount) {
    DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
    symbols.setGroupingSeparator(' ');
    DecimalFormat format = new DecimalFormat("#,##0", symbols);
    format.setRoundingMode(HALF_UP);
    return format.format(amount);
  }
}
