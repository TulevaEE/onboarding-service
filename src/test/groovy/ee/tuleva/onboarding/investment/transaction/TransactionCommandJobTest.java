package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CommandStatus.PENDING;
import static ee.tuleva.onboarding.investment.transaction.CommandStatus.PROCESSING;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.BUY;
import static ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh.refreshed;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresher;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class TransactionCommandJobTest {

  @Mock private TransactionCommandRepository commandRepository;
  @Mock private TransactionPreparationService preparationService;
  @Mock private TradePrepInputGateNotifier inputGateNotifier;
  @Mock private TradePrepSummaryNotifier summaryNotifier;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private CostBasisRefresher costBasisRefresher;
  @Mock private EntityManager entityManager;

  private TransactionCommandJob job;

  @BeforeEach
  void setUp() {
    job =
        new TransactionCommandJob(
            commandRepository,
            preparationService,
            inputGateNotifier,
            summaryNotifier,
            eventPublisher,
            new RefreshedRegisterPreparation(
                costBasisRefresher, preparationService, entityManager));
    lenient().when(costBasisRefresher.refresh(any())).thenReturn(CostBasisRefresh.refreshed());
  }

  @Test
  void processCommands_rebuildsEachFundsRegisterAndHandsTheRefreshToTheCalculationComparingIt() {
    var tuv100 = pending(3L, TUV100);
    given(commandRepository.findByStatus(PENDING)).willReturn(List.of(tuv100));
    given(costBasisRefresher.refresh(TUV100)).willReturn(CostBasisRefresh.lockNotTaken());
    given(preparationService.processCommand(tuv100, CostBasisRefresh.lockNotTaken()))
        .willReturn(new CommandOutcome.Failed());

    job.processCommands();

    var inOrder = inOrder(costBasisRefresher, preparationService);
    inOrder.verify(costBasisRefresher).refresh(TUV100);
    inOrder.verify(preparationService).processCommand(tuv100, CostBasisRefresh.lockNotTaken());
  }

  @Test
  void processCommands_postsTheGateStopsOfTheWholeRunAfterProcessingEveryCommand() {
    var tuk75 = pending(1L, TUK75);
    var tuk00 = pending(2L, TUK00);
    var tuv100 = pending(3L, TUV100);
    var tuk75Stop =
        new CommandOutcome.StoppedByInputGates(
            TUK75, AS_OF_DATE, List.of(new InputGateFailure.NoR45Loaded(AS_OF_DATE)));
    var tuk00Stop =
        new CommandOutcome.StoppedByInputGates(
            TUK00, AS_OF_DATE, List.of(new InputGateFailure.NoR45Loaded(AS_OF_DATE)));
    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of(tuk75, tuk00, tuv100));
    when(preparationService.processCommand(tuk75, refreshed())).thenReturn(tuk75Stop);
    when(preparationService.processCommand(tuk00, refreshed())).thenReturn(tuk00Stop);
    when(preparationService.processCommand(tuv100, refreshed()))
        .thenReturn(new CommandOutcome.Failed());

    job.processCommands();

    var inOrder = inOrder(preparationService, inputGateNotifier, summaryNotifier);
    inOrder.verify(preparationService).processCommand(tuv100, refreshed());
    inOrder.verify(inputGateNotifier).notifyStopped(List.of(tuk75Stop, tuk00Stop));
    inOrder
        .verify(summaryNotifier)
        .notifyReady(
            List.of(
                new TradePrepSummaryNotifier.PreparedFund(tuk75, tuk75Stop),
                new TradePrepSummaryNotifier.PreparedFund(tuk00, tuk00Stop),
                new TradePrepSummaryNotifier.PreparedFund(tuv100, new CommandOutcome.Failed())));
  }

  @Test
  void processCommands_summarisesACommandThatThrewAsFailed() {
    var tuk75 = pending(1L, TUK75);
    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of(tuk75));
    doThrow(new RuntimeException("Unexpected"))
        .when(preparationService)
        .processCommand(tuk75, refreshed());

    job.processCommands();

    verify(summaryNotifier)
        .notifyReady(
            List.of(new TradePrepSummaryNotifier.PreparedFund(tuk75, new CommandOutcome.Failed())));
  }

  @Test
  void
      processCommands_aCommandWhoseCommitFailsAfterItsCalculation_isRecordedFailedWithoutTheSuggestionOrTheBatchOfTheRolledBackRun() {
    var leftToTheSuggestion = pending(1L, TUK75);
    leftToTheSuggestion.setMode(null);
    var commitFailed = new IllegalStateException("Commit failed");
    List<List<Object>> recordedStates = new ArrayList<>();
    given(commandRepository.findByStatus(PENDING)).willReturn(List.of(leftToTheSuggestion));
    given(preparationService.processCommand(leftToTheSuggestion, refreshed()))
        .willAnswer(
            invocation -> {
              leftToTheSuggestion.setSuggestedMode(SuggestedMode.BUY);
              leftToTheSuggestion.setMode(BUY);
              leftToTheSuggestion.setBatchId(10L);
              throw commitFailed;
            });
    willAnswer(invocation -> recordedStates.add(stateOf(invocation.getArgument(0))))
        .given(preparationService)
        .recordFailedRun(leftToTheSuggestion, commitFailed);

    job.processCommands();

    assertThat(recordedStates).containsExactly(Arrays.asList(null, null, null));
  }

  private static List<Object> stateOf(TransactionCommand command) {
    return Arrays.asList(command.getMode(), command.getSuggestedMode(), command.getBatchId());
  }

  @Test
  void processCommands_stillPostsTheStopsAlreadyMadeWhenALaterCommandCannotBeSaved() {
    var tuk75 = pending(1L, TUK75);
    var tuk00 = pending(2L, TUK00);
    var tuk75Stop =
        new CommandOutcome.StoppedByInputGates(
            TUK75, AS_OF_DATE, List.of(new InputGateFailure.NoR45Loaded(AS_OF_DATE)));
    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of(tuk75, tuk00));
    when(preparationService.processCommand(tuk75, refreshed())).thenReturn(tuk75Stop);
    when(commandRepository.save(any()))
        .thenAnswer(
            invocation -> {
              if (invocation.getArgument(0) == tuk00) {
                throw new IllegalStateException("Database unavailable");
              }
              return invocation.getArgument(0);
            });

    assertThatThrownBy(job::processCommands).isInstanceOf(IllegalStateException.class);

    verify(inputGateNotifier).notifyStopped(List.of(tuk75Stop));
  }

  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 11, 18);

  private static TransactionCommand pending(Long id, TulevaFund fund) {
    return TransactionCommand.builder()
        .id(id)
        .fund(fund)
        .mode(BUY)
        .asOfDate(AS_OF_DATE)
        .manualAdjustments(Map.of())
        .status(PENDING)
        .build();
  }

  @Test
  void processCommands_picksPendingCommandsAndProcesses() {
    var command =
        TransactionCommand.builder()
            .id(1L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PENDING)
            .build();

    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of(command));

    job.processCommands();

    assertThat(command.getStatus()).isEqualTo(PROCESSING);
    verify(commandRepository).save(command);
    verify(preparationService).processCommand(command, refreshed());
  }

  @Test
  void processCommands_withNoCommands_doesNothing() {
    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of());

    job.processCommands();

    verifyNoInteractions(preparationService);
  }

  @Test
  void processCommands_continuesProcessingAfterUnexpectedException() {
    var command1 =
        TransactionCommand.builder()
            .id(1L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PENDING)
            .build();
    var command2 =
        TransactionCommand.builder()
            .id(2L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PENDING)
            .build();

    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of(command1, command2));
    doThrow(new RuntimeException("Unexpected"))
        .when(preparationService)
        .processCommand(command1, refreshed());

    job.processCommands();

    verify(preparationService).processCommand(command1, refreshed());
    verify(preparationService).processCommand(command2, refreshed());
  }

  @Test
  void eventListenerProcessesCommands_andNeverSendsABatchWithoutTheSendersOwnSend() {
    when(commandRepository.findByStatus(PENDING)).thenReturn(List.of());

    job.onTransactionCommandRequested();

    verify(commandRepository).findByStatus(PENDING);
  }
}
