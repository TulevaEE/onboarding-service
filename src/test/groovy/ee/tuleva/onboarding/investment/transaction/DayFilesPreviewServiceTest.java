package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DRAFT;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.SEB_FUND;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.never;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.investment.transaction.Actor.TokenOperator;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailDrafts;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.DraftDay;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.investment.transaction.export.FileStamp;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailDraft;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class DayFilesPreviewServiceTest {

  private static final TokenOperator OPERATOR_7 = new TokenOperator("operator-7");
  private static final OrderEmailDraft SEB_FUND_DRAFT =
      new OrderEmailDraft(
          OrderEmail.SEB_FUND,
          List.of("funds@seb.example"),
          List.of("funds@tuleva.ee"),
          "Tuleva fund orders 11.06.2026",
          "SEB_FUND_ORDERS_11062026.csv",
          "Hi!\n\nPlease find attached Tuleva fund orders.\n\nBest regards,\n",
          List.of());

  @Spy
  private Clock clock =
      Clock.fixed(Instant.parse("2026-06-11T09:00:00Z"), ZoneId.of("Europe/Tallinn"));

  @Mock private TransactionBatchRepository batchRepository;
  @Mock private DayFilesBuilder dayFilesBuilder;
  @Mock private CustodianOrderEmailDrafts emailDrafts;

  @InjectMocks private DayFilesPreviewService service;

  @Test
  void
      previewDay_returnsTheDaysFilesInSendOrderWithTheFingerprintOfTheFilesAlone_theirEmailDrafts_andConfirmsNothing() {
    TransactionBatch tuk75 = batch(10L, DRAFT);
    TransactionBatch tuv100 = batch(11L, TUV100, DRAFT);
    given(batchRepository.findById(10L)).willReturn(Optional.of(tuk75));
    given(batchRepository.findById(11L)).willReturn(Optional.of(tuv100));
    byte[] sebFundFile = "Original reference;Client name\nuuid;fund".getBytes(UTF_8);
    Map<ExportFile, byte[]> brokerFiles = Map.of(SEB_FUND, sebFundFile);
    given(dayFilesBuilder.build(List.of(tuk75, tuv100), Instant.parse("2026-06-11T09:00:00Z")))
        .willReturn(new DayFiles(List.of(), brokerFiles));
    given(
            emailDrafts.of(
                new DraftDay(
                    LocalDate.parse("2026-06-11"),
                    FileStamp.firstPackage(Instant.parse("2026-06-11T09:00:00Z")),
                    List.of(),
                    brokerFiles)))
        .willReturn(List.of(SEB_FUND_DRAFT));

    DayFilesPreview preview =
        service.previewDay(
            List.of(new ReviewedBatch(11L, 3L), new ReviewedBatch(10L, 3L)), OPERATOR_7);

    assertThat(preview)
        .isEqualTo(
            new DayFilesPreview(
                DayFilesFingerprint.of(brokerFiles).value(),
                List.of(
                    new DayFilesPreview.PreviewedFile(
                        "sebFundXlsx",
                        "SEB_FUND_ORDERS_11062026.csv",
                        "text/csv",
                        Base64.getEncoder().encodeToString(sebFundFile))),
                List.of(SEB_FUND_DRAFT)));
    assertThat(List.of(tuk75, tuv100))
        .extracting(TransactionBatch::getStatus, TransactionBatch::getConfirmedBy)
        .containsOnly(tuple(DRAFT, null));
    then(batchRepository).should(never()).saveAndFlush(any());
  }

  @Test
  void previewDay_aBatchChangedSinceItWasReviewed_isAConflictAndBuildsNoFiles() {
    given(batchRepository.findById(10L)).willReturn(Optional.of(batch(10L, DRAFT)));

    assertThatThrownBy(() -> service.previewDay(List.of(new ReviewedBatch(10L, 2L)), OPERATOR_7))
        .isInstanceOf(ResponseStatusException.class)
        .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
        .isEqualTo(409);
    then(dayFilesBuilder).shouldHaveNoInteractions();
  }

  @Test
  void previewDay_anAlreadySentBatch_isAConflictAndBuildsNoFiles() {
    given(batchRepository.findById(10L)).willReturn(Optional.of(batch(10L, SENT)));

    assertThatThrownBy(() -> service.previewDay(List.of(new ReviewedBatch(10L, 3L)), OPERATOR_7))
        .isInstanceOf(ResponseStatusException.class)
        .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
        .isEqualTo(409);
    then(dayFilesBuilder).shouldHaveNoInteractions();
  }

  private static TransactionBatch batch(Long id, BatchStatus status) {
    return batch(id, TUK75, status);
  }

  private static TransactionBatch batch(Long id, TulevaFund fund, BatchStatus status) {
    return TransactionBatch.builder()
        .id(id)
        .fund(fund)
        .status(status)
        .version(3L)
        .createdBy("system")
        .createdAt(Instant.parse("2026-06-10T09:00:00Z"))
        .metadata(Map.of())
        .build();
  }
}
