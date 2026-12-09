package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PevaRavaLimitNoticeTest {

  private static final PevaRavaLimitDates JANUARY_2027 =
      new PevaRavaLimitDates(
          LocalDate.of(2027, 1, 4),
          LocalDate.of(2026, 12, 18),
          LocalDate.of(2026, 12, 21),
          LocalDate.of(2026, 12, 31),
          LocalDate.of(2027, 1, 5),
          LocalDate.of(2026, 12, 15));

  private static final PevaRavaReportUploads FRESH =
      new PevaRavaReportUploads(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 16));

  private static final Map<TulevaFund, PevaRavaPaymentLimit> BOTH_FUNDS =
      Map.of(
          TUK75,
          new PevaRavaPaymentLimit(
              new BigDecimal("2104551.40"),
              new BigDecimal("3795200.60"),
              new BigDecimal("6400000")),
          TUK00,
          new PevaRavaPaymentLimit(
              new BigDecimal("310000.49"), new BigDecimal("688000.50"), new BigDecimal("1200000")));

  @Test
  void limitsMessage_givesEachFundOneFigureForTheDayAndTheMonthAndWhatGoesOutEachDay() {
    PevaRavaLimitNotice notice = new PevaRavaLimitNotice(JANUARY_2027, FRESH, BOTH_FUNDS);

    assertThat(notice.limitsMessage())
        .isEqualTo(
            "💶 SEB makselimiidid, täitmispäev 04.01.2027 (R17 laaditud 15.12, R21 laaditud 16.12)\n"
                + "TUK75: päeva- ja kuulimiit 01.2027 6 400 000 € (04.01 PIK ja vahetus 2 104 551 €,"
                + " 05.01 RAVA 3 795 201 €)\n"
                + "TUK00: päeva- ja kuulimiit 01.2027 1 200 000 € (04.01 PIK ja vahetus 310 000 €,"
                + " 05.01 RAVA 688 001 €)\n"
                + "Sea need limiidid mõlemale allkirjastajale hiljemalt 31.12.");
  }

  @Test
  void limitsMessage_namesAFundTheReportsHaveNoRowsForInsteadOfShowingZero() {
    PevaRavaLimitNotice notice =
        new PevaRavaLimitNotice(JANUARY_2027, FRESH, Map.of(TUK75, BOTH_FUNDS.get(TUK75)));

    assertThat(notice.limitsMessage())
        .isEqualTo(
            "💶 SEB makselimiidid, täitmispäev 04.01.2027 (R17 laaditud 15.12, R21 laaditud 16.12)\n"
                + "TUK75: päeva- ja kuulimiit 01.2027 6 400 000 € (04.01 PIK ja vahetus 2 104 551 €,"
                + " 05.01 RAVA 3 795 201 €)\n"
                + "TUK00: R17-s ega R21-s pole selle fondi ridu, limiiti ei saa arvutada\n"
                + "Sea need limiidid mõlemale allkirjastajale hiljemalt 31.12.");
  }

  @Test
  void reportsAreFresh_onlyWhenBothWereUploadedOnOrAfterTheFifteenthOfTheMonthBefore() {
    assertThat(new PevaRavaLimitNotice(JANUARY_2027, FRESH, BOTH_FUNDS).reportsAreFresh()).isTrue();
    assertThat(
            new PevaRavaLimitNotice(
                    JANUARY_2027,
                    new PevaRavaReportUploads(
                        LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 16)),
                    BOTH_FUNDS)
                .reportsAreFresh())
        .isFalse();
    assertThat(
            new PevaRavaLimitNotice(
                    JANUARY_2027,
                    new PevaRavaReportUploads(LocalDate.of(2026, 12, 15), null),
                    BOTH_FUNDS)
                .reportsAreFresh())
        .isFalse();
  }

  @Test
  void staleReportsMessage_namesOnlyTheReportsThatAreMissingOrTooOld() {
    PevaRavaLimitNotice notice =
        new PevaRavaLimitNotice(
            JANUARY_2027, new PevaRavaReportUploads(LocalDate.of(2026, 12, 10), null), Map.of());

    assertThat(notice.staleReportsMessage())
        .isEqualTo(
            "⚠️ SEB makselimiidid, täitmispäev 04.01.2027: R17 laaditud 10.12, R21 puudub"
                + " (vaja 15.12 või hiljem)\n"
                + "Laadi värske R17 ja R21. Limiidid peavad olema seatud hiljemalt 31.12.");
  }

  @Test
  void staleReportsMessage_leavesOutAFreshReport() {
    PevaRavaLimitNotice notice =
        new PevaRavaLimitNotice(
            JANUARY_2027, new PevaRavaReportUploads(LocalDate.of(2026, 12, 16), null), Map.of());

    assertThat(notice.staleReportsMessage())
        .isEqualTo(
            "⚠️ SEB makselimiidid, täitmispäev 04.01.2027: R21 puudub (vaja 15.12 või hiljem)\n"
                + "Laadi värske R21. Limiidid peavad olema seatud hiljemalt 31.12.");
  }

  @Test
  void executionDayMessage_saysWhatIsPaidTodayAndRepeatsTheLimitsToCheck() {
    PevaRavaLimitNotice notice = new PevaRavaLimitNotice(JANUARY_2027, FRESH, BOTH_FUNDS);

    assertThat(notice.executionDayMessage())
        .isEqualTo(
            "💶 Täna on täitmispäev: PIK ja vahetuse neto makstakse kohe, kui maksenõue tuleb"
                + " (12–16). RAVA maksenõue tuleb 16–24, makse 05.01.\n"
                + "Kontrolli, et makselimiidid on vähemalt: TUK75 6 400 000 €, TUK00 1 200 000 €.");
  }

  @Test
  void executionDayMessage_namesAFundTheReportsHaveNoRowsForInsteadOfDroppingIt() {
    PevaRavaLimitNotice notice =
        new PevaRavaLimitNotice(JANUARY_2027, FRESH, Map.of(TUK75, BOTH_FUNDS.get(TUK75)));

    assertThat(notice.executionDayMessage())
        .isEqualTo(
            "💶 Täna on täitmispäev: PIK ja vahetuse neto makstakse kohe, kui maksenõue tuleb"
                + " (12–16). RAVA maksenõue tuleb 16–24, makse 05.01.\n"
                + "Kontrolli, et makselimiidid on vähemalt: TUK75 6 400 000 €.\n"
                + "TUK00: R17-s ega R21-s pole selle fondi ridu, limiiti ei saa arvutada");
  }

  @Test
  void executionDayMessage_withFreshReportsButNoLimitForEitherFundNamesBoth() {
    PevaRavaLimitNotice notice = new PevaRavaLimitNotice(JANUARY_2027, FRESH, Map.of());

    assertThat(notice.executionDayMessage())
        .isEqualTo(
            "💶 Täna on täitmispäev: PIK ja vahetuse neto makstakse kohe, kui maksenõue tuleb"
                + " (12–16). RAVA maksenõue tuleb 16–24, makse 05.01.\n"
                + "Kontrolli, et makselimiidid on seatud.\n"
                + "TUK75: R17-s ega R21-s pole selle fondi ridu, limiiti ei saa arvutada\n"
                + "TUK00: R17-s ega R21-s pole selle fondi ridu, limiiti ei saa arvutada");
  }

  @Test
  void limitsAreComplete_onlyWhenEveryPevaRavaFundHasALimit() {
    assertThat(new PevaRavaLimitNotice(JANUARY_2027, FRESH, BOTH_FUNDS).limitsAreComplete())
        .isTrue();
    assertThat(
            new PevaRavaLimitNotice(JANUARY_2027, FRESH, Map.of(TUK75, BOTH_FUNDS.get(TUK75)))
                .limitsAreComplete())
        .isFalse();
    assertThat(new PevaRavaLimitNotice(JANUARY_2027, FRESH, Map.of()).limitsAreComplete())
        .isFalse();
  }

  @Test
  void executionDayMessage_withMissingOrOldReportsSaysWhyItShowsNoFigures() {
    PevaRavaLimitNotice notice =
        new PevaRavaLimitNotice(
            JANUARY_2027, new PevaRavaReportUploads(LocalDate.of(2026, 12, 10), null), Map.of());

    assertThat(notice.executionDayMessage())
        .isEqualTo(
            "💶 Täna on täitmispäev: PIK ja vahetuse neto makstakse kohe, kui maksenõue tuleb"
                + " (12–16). RAVA maksenõue tuleb 16–24, makse 05.01.\n"
                + "Kontrolli, et makselimiidid on seatud. Limiite siin pole: R17 laaditud 10.12,"
                + " R21 puudub (vaja 15.12 või hiljem).");
  }

  @Test
  void ravaPaymentDayMessage_saysRavaIsPaidTodayAndToSetTheLimitsBackAfterwards() {
    PevaRavaLimitNotice notice = new PevaRavaLimitNotice(JANUARY_2027, FRESH, BOTH_FUNDS);

    assertThat(notice.ravaPaymentDayMessage())
        .isEqualTo(
            "💶 Täna makstakse RAVA (maksenõue tuli 04.01 16–24).\n"
                + "Pärast makset sea makselimiidid tagasi.");
  }
}
