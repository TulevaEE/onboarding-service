package ee.tuleva.onboarding.investment.report.publishing;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.report.publishing.data.InvestmentReportDataService;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportContext;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportPdfGenerator;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InvestmentReportFilesTest {

  private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
  private static final LocalDate OCTOBER_30 = LocalDate.of(2026, 10, 30);
  private static final byte[] A_PDF = {0x25, 0x50, 0x44, 0x46};

  private static final Clock EARLY_ON_1_DECEMBER_IN_TALLINN_STILL_NOVEMBER_IN_UTC =
      Clock.fixed(Instant.parse("2026-11-30T22:30:00Z"), ZoneOffset.UTC);

  @Mock private InvestmentReportDataService dataService;
  @Mock private InvestmentReportPdfGenerator pdfGenerator;

  private InvestmentReportFiles files;

  @BeforeEach
  void setUp() {
    files =
        new InvestmentReportFiles(
            dataService,
            pdfGenerator,
            new PublicHolidays(),
            EARLY_ON_1_DECEMBER_IN_TALLINN_STILL_NOVEMBER_IN_UTC);
  }

  @ParameterizedTest
  @CsvSource({
    "TUK75, tuleva-maailma-aktsiate-pensionifondi-investeeringute-aruanne-2026-10.pdf",
    "TUK00, tuleva-maailma-volakirjade-pensionifondi-investeeringute-aruanne-2026-10.pdf",
    "TUV100, tuleva-iii-samba-pensionifondi-investeeringute-aruanne-2026-10.pdf",
    "TKF100, tuleva-taiendava-kogumisfondi-investeeringute-aruanne-2026-10.pdf"
  })
  void namesTheReportAsTheFundPagesLinkIt(TulevaFund fund, String linkedFilename) {
    givenAMonthEndReport(fund, new BigDecimal("0.998"));
    given(pdfGenerator.generatePdf(any())).willReturn(A_PDF);

    var file = files.fileFor(fund, OCTOBER);

    assertThat(file.filename()).isEqualTo(linkedFilename);
  }

  @Test
  void givesTheFundsGeneratedPdfForTheMonth() {
    givenAMonthEndReport(TUK75, new BigDecimal("0.998"));
    given(pdfGenerator.generatePdf(any())).willReturn(A_PDF);

    var file = files.fileFor(TUK75, OCTOBER);

    assertThat(file.fund()).isEqualTo(TUK75);
    assertThat(file.month()).isEqualTo(OCTOBER);
    assertThat(Base64.getDecoder().decode(file.pdf())).isEqualTo(A_PDF);
  }

  @Test
  void makesNoReportForAMonthThatHasNotEnded() {
    assertThatThrownBy(() -> files.fileFor(TUK75, YearMonth.of(2026, 12)))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(dataService, pdfGenerator);
  }

  @Test
  void makesTheLastMonthsReportOnceTheMonthHasEndedInTallinn() {
    var november = YearMonth.of(2026, 11);
    given(dataService.findNavDate(TUK75, november))
        .willReturn(Optional.of(LocalDate.of(2026, 11, 30)));
    given(dataService.getReportData(TUK75, november))
        .willReturn(aReport(TUK75, new BigDecimal("1.000")));
    given(pdfGenerator.generatePdf(any())).willReturn(A_PDF);

    assertThat(files.fileFor(TUK75, november).month()).isEqualTo(november);
  }

  @Test
  void makesNoReportWithoutAPublishedNavInTheMonth() {
    given(dataService.findNavDate(TUK75, OCTOBER)).willReturn(Optional.empty());

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void makesNoReportFromAMidMonthNav() {
    given(dataService.findNavDate(TUK75, OCTOBER))
        .willReturn(Optional.of(LocalDate.of(2026, 10, 24)));

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void makesNoReportWhileTheMonthEndNavOfAFundPricedADayLaterIsNotPublishedYet() {
    given(dataService.findNavDate(TUK75, OCTOBER))
        .willReturn(Optional.of(LocalDate.of(2026, 10, 29)));

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void makesNoReportFromANavDatedAfterTheMonthsLastWorkingDay() {
    given(dataService.findNavDate(TUK75, OCTOBER))
        .willReturn(Optional.of(LocalDate.of(2026, 10, 31)));

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @Test
  void makesTheReportFromTheNavOfTheMonthsLastWorkingDay() {
    var december = YearMonth.of(2025, 12);
    var filesInJanuary =
        new InvestmentReportFiles(
            dataService,
            pdfGenerator,
            new PublicHolidays(),
            Clock.fixed(Instant.parse("2026-01-02T10:00:00Z"), ZoneOffset.UTC));
    given(dataService.findNavDate(TUK75, december))
        .willReturn(Optional.of(LocalDate.of(2025, 12, 31)));
    given(dataService.getReportData(TUK75, december))
        .willReturn(aReport(TUK75, new BigDecimal("1.000")));
    given(pdfGenerator.generatePdf(any())).willReturn(A_PDF);

    assertThat(filesInJanuary.fileFor(TUK75, december).pdf()).isNotEmpty();
  }

  @Test
  void makesTheReportWhenItsQuantitiesDifferFromTheCostBasis() {
    givenAMonthEndReport(TUK75, new BigDecimal("0.998"));
    given(dataService.validateQuantities(TUK75, OCTOBER))
        .willReturn(List.of("TUK75 IE00BFG1TM61: quantity mismatch"));
    given(pdfGenerator.generatePdf(any())).willReturn(A_PDF);

    assertThat(files.fileFor(TUK75, OCTOBER).pdf()).isNotEmpty();
  }

  @ParameterizedTest
  @CsvSource({"0.984", "1.016"})
  void makesNoReportWhoseAssetsDoNotAddUpToTheNav(BigDecimal assetsShareOfNav) {
    givenAMonthEndReport(TUK75, assetsShareOfNav);

    assertThatThrownBy(() -> files.fileFor(TUK75, OCTOBER))
        .isInstanceOf(InvestmentReportRefusedException.class);
    verifyNoInteractions(pdfGenerator);
  }

  @ParameterizedTest
  @CsvSource({"0.985", "1.015"})
  void makesTheReportWhenTheAssetsAreAtTheEdgeOfTheTolerance(BigDecimal assetsShareOfNav) {
    givenAMonthEndReport(TUK75, assetsShareOfNav);
    given(pdfGenerator.generatePdf(any())).willReturn(A_PDF);

    assertThat(files.fileFor(TUK75, OCTOBER).pdf()).isNotEmpty();
  }

  private void givenAMonthEndReport(TulevaFund fund, BigDecimal assetsShareOfNav) {
    given(dataService.findNavDate(fund, OCTOBER)).willReturn(Optional.of(OCTOBER_30));
    given(dataService.getReportData(fund, OCTOBER)).willReturn(aReport(fund, assetsShareOfNav));
  }

  private static InvestmentReportContext aReport(TulevaFund fund, BigDecimal assetsShareOfNav) {
    return new InvestmentReportContext(
        fund.getCode(),
        "30.10.2026",
        List.of(),
        null,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        null,
        List.of(),
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        null,
        BigDecimal.ZERO,
        null,
        assetsShareOfNav,
        new BigDecimal("10000000"));
  }
}
