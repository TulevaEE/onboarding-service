package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.FtConfirmationType.CANCELLATION;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.investment.transaction.FtConfirmation;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FtConfirmationImportJobTest {

  private static final Clock FIXED_CLOCK =
      Clock.fixed(Instant.parse("2026-06-09T08:00:00Z"), ZoneOffset.UTC);
  private static final String KEY_1 = "ft-confirmations/a.pdf";
  private static final String KEY_2 = "ft-confirmations/b.pdf";

  @Mock private FtConfirmationS3Source s3Source;
  @Mock private FtConfirmationPdfParser parser;
  @Mock private FtConfirmationVerificationService verificationService;
  @Mock private FtUnconfirmedTradeCheck unconfirmedTradeCheck;
  @Mock private FtUnreadableConfirmationWarning unreadableWarning;

  private FtConfirmationImportJob job;

  @BeforeEach
  void setUp() {
    job =
        new FtConfirmationImportJob(
            s3Source,
            parser,
            verificationService,
            unconfirmedTradeCheck,
            unreadableWarning,
            FIXED_CLOCK);
  }

  @Test
  void run_parsesAndVerifiesEachListedConfirmation() {
    byte[] bytes1 = "pdf-1".getBytes();
    byte[] bytes2 = "pdf-2".getBytes();
    FtConfirmation confirmation1 = confirmation("IE00BFG1TM61");
    FtConfirmation confirmation2 = confirmation("IE000I9HGDZ3");
    given(s3Source.list()).willReturn(List.of(KEY_1, KEY_2));
    given(s3Source.get(KEY_1)).willReturn(Optional.of(bytes1));
    given(s3Source.get(KEY_2)).willReturn(Optional.of(bytes2));
    given(parser.parse(bytes1)).willReturn(confirmation1);
    given(parser.parse(bytes2)).willReturn(confirmation2);
    given(verificationService.verifyAll(any(), any())).willReturn(List.of());

    job.run();

    verify(verificationService)
        .verifyAll(List.of(confirmation1, confirmation2), FtConfirmationImportJob.JOB_ACTOR);
    verify(unconfirmedTradeCheck)
        .check(List.of(confirmation1, confirmation2), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_theSamePdfInTwoEmails_isVerifiedOnce() {
    givenPdfs(
        "ft-confirmations/MID1-00_firstemail.pdf", confirmation("IE00BFG1TM61"),
        "ft-confirmations/MID1-00_secondemail.pdf", confirmation("IE00BFG1TM61"));

    job.run();

    verify(verificationService)
        .verifyAll(List.of(confirmation("IE00BFG1TM61")), FtConfirmationImportJob.JOB_ACTOR);
    verify(unconfirmedTradeCheck)
        .check(List.of(confirmation("IE00BFG1TM61")), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_theSamePdfInTwoEmailsWrittenWithOtherDecimals_isVerifiedOnce() {
    FtConfirmation otherDecimals =
        new FtConfirmation(
            TulevaFund.TKF100,
            "IE00BFG1TM61",
            LocalDate.of(2026, 1, 15),
            new BigDecimal("2500.00"),
            new BigDecimal("12.3456"));
    givenPdfs(
        "ft-confirmations/MID1-00_firstemail.pdf",
        confirmation("IE00BFG1TM61"),
        "ft-confirmations/MID1-00_secondemail.pdf",
        otherDecimals);

    job.run();

    verify(verificationService)
        .verifyAll(List.of(confirmation("IE00BFG1TM61")), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_cancellationNamedLikeTheConfirmationItCancels_isVerifiedBesideIt() {
    givenPdfs(
        "ft-confirmations/MID1-00_firstemail.pdf", confirmation("IE00BFG1TM61"),
        "ft-confirmations/MID1-00_secondemail.pdf", cancellation("IE00BFG1TM61"));

    job.run();

    verify(verificationService)
        .verifyAll(
            List.of(confirmation("IE00BFG1TM61"), cancellation("IE00BFG1TM61")),
            FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_theSameTradeSentAgainUnderANewAllocationId_isVerifiedAgain() {
    givenPdfs(
        "ft-confirmations/MID1-00.pdf", confirmation("IE00BFG1TM61"),
        "ft-confirmations/MID2-00_secondemail.pdf", confirmation("IE00BFG1TM61"));

    job.run();

    verify(verificationService)
        .verifyAll(
            List.of(confirmation("IE00BFG1TM61"), confirmation("IE00BFG1TM61")),
            FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_noPdfs_verifiesNothing_butStillLooksForTradesFtNeverConfirmed() {
    given(s3Source.list()).willReturn(List.of());

    job.run();

    verifyNoInteractions(parser, verificationService);
    verify(unconfirmedTradeCheck).check(List.of(), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_objectDisappearedBeforeFetch_skipsItAndVerifiesTheRest() {
    byte[] bytes2 = "pdf-2".getBytes();
    FtConfirmation confirmation2 = confirmation("IE000I9HGDZ3");
    given(s3Source.list()).willReturn(List.of(KEY_1, KEY_2));
    given(s3Source.get(KEY_1)).willReturn(Optional.empty());
    given(s3Source.get(KEY_2)).willReturn(Optional.of(bytes2));
    given(parser.parse(bytes2)).willReturn(confirmation2);
    given(verificationService.verifyAll(any(), any())).willReturn(List.of());

    job.run();

    verify(verificationService)
        .verifyAll(List.of(confirmation2), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_pdfThatFailsToFetch_isSkipped_andTheRestVerifiedAndCheckedForUnconfirmedTrades() {
    byte[] bytes2 = "pdf-2".getBytes();
    FtConfirmation confirmation2 = confirmation("IE000I9HGDZ3");
    given(s3Source.list()).willReturn(List.of(KEY_1, KEY_2));
    given(s3Source.get(KEY_1)).willThrow(new IllegalStateException("S3 read failed"));
    given(s3Source.get(KEY_2)).willReturn(Optional.of(bytes2));
    given(parser.parse(bytes2)).willReturn(confirmation2);
    given(verificationService.verifyAll(any(), any())).willReturn(List.of());

    job.run();

    verify(verificationService)
        .verifyAll(List.of(confirmation2), FtConfirmationImportJob.JOB_ACTOR);
    verify(unconfirmedTradeCheck).check(List.of(confirmation2), FtConfirmationImportJob.JOB_ACTOR);
    verify(unreadableWarning).publish(List.of());
  }

  @Test
  void run_unparsablePdf_skipsItAndVerifiesTheRest() {
    byte[] bytes1 = "bad-pdf".getBytes();
    byte[] bytes2 = "pdf-2".getBytes();
    FtConfirmation confirmation2 = confirmation("IE000I9HGDZ3");
    given(s3Source.list()).willReturn(List.of(KEY_1, KEY_2));
    given(s3Source.get(KEY_1)).willReturn(Optional.of(bytes1));
    given(s3Source.get(KEY_2)).willReturn(Optional.of(bytes2));
    given(parser.parse(bytes1)).willThrow(new FtConfirmationPdfParseException("malformed"));
    given(parser.parse(bytes2)).willReturn(confirmation2);
    given(verificationService.verifyAll(any(), any())).willReturn(List.of());

    job.run();

    verify(verificationService)
        .verifyAll(List.of(confirmation2), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_pdfThatCannotBeParsed_isHandedOnToBeWarnedAboutWithWhyNot() {
    givenOnePdfThatCannotBeParsed();

    job.run();

    verify(unreadableWarning).publish(List.of(new FtUnreadableConfirmation(KEY_1, "malformed")));
  }

  @Test
  void run_warningAboutAnUnreadablePdfFails_doesNotStopTheCheckForTradesFtNeverConfirmed() {
    givenOnePdfThatCannotBeParsed();
    willThrow(new RuntimeException("db down")).given(unreadableWarning).publish(any());

    assertThatCode(job::run).doesNotThrowAnyException();
    verify(unconfirmedTradeCheck).check(List.of(), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_allPdfsFailToParse_doesNotCallVerifyAll() {
    byte[] bytes1 = "bad-pdf".getBytes();
    given(s3Source.list()).willReturn(List.of(KEY_1));
    given(s3Source.get(KEY_1)).willReturn(Optional.of(bytes1));
    given(parser.parse(bytes1)).willThrow(new FtConfirmationPdfParseException("malformed"));

    job.run();

    verify(verificationService, never()).verifyAll(any(), any());
    verify(unconfirmedTradeCheck).check(List.of(), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_verifyAllThrows_doesNotPropagate() {
    byte[] bytes1 = "pdf-1".getBytes();
    FtConfirmation confirmation1 = confirmation("IE00BFG1TM61");
    given(s3Source.list()).willReturn(List.of(KEY_1));
    given(s3Source.get(KEY_1)).willReturn(Optional.of(bytes1));
    given(parser.parse(bytes1)).willReturn(confirmation1);
    given(verificationService.verifyAll(any(), any())).willThrow(new RuntimeException("db down"));

    assertThatCode(job::run).doesNotThrowAnyException();
    verify(unconfirmedTradeCheck).check(List.of(confirmation1), FtConfirmationImportJob.JOB_ACTOR);
  }

  @Test
  void run_unconfirmedTradeCheckThrows_doesNotPropagate() {
    given(s3Source.list()).willReturn(List.of());
    willThrow(new RuntimeException("db down")).given(unconfirmedTradeCheck).check(any(), any());

    assertThatCode(job::run).doesNotThrowAnyException();
  }

  private void givenOnePdfThatCannotBeParsed() {
    byte[] bytes1 = "bad-pdf".getBytes();
    given(s3Source.list()).willReturn(List.of(KEY_1));
    given(s3Source.get(KEY_1)).willReturn(Optional.of(bytes1));
    given(parser.parse(bytes1)).willThrow(new FtConfirmationPdfParseException("malformed"));
  }

  private void givenPdfs(
      String firstKey, FtConfirmation first, String secondKey, FtConfirmation second) {
    byte[] firstBytes = firstKey.getBytes();
    byte[] secondBytes = secondKey.getBytes();
    given(s3Source.list()).willReturn(List.of(firstKey, secondKey));
    given(s3Source.get(firstKey)).willReturn(Optional.of(firstBytes));
    given(s3Source.get(secondKey)).willReturn(Optional.of(secondBytes));
    given(parser.parse(firstBytes)).willReturn(first);
    given(parser.parse(secondBytes)).willReturn(second);
    given(verificationService.verifyAll(any(), any())).willReturn(List.of());
  }

  private static FtConfirmation cancellation(String isin) {
    return new FtConfirmation(
        TulevaFund.TKF100,
        isin,
        LocalDate.of(2026, 1, 15),
        new BigDecimal("2500"),
        new BigDecimal("12.345600"),
        CANCELLATION,
        null);
  }

  private static FtConfirmation confirmation(String isin) {
    return new FtConfirmation(
        TulevaFund.TKF100,
        isin,
        LocalDate.of(2026, 1, 15),
        new BigDecimal("2500"),
        new BigDecimal("12.345600"));
  }
}
