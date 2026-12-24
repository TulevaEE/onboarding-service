package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R16Phase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.IGNORE;
import static ee.tuleva.onboarding.investment.epis.R16Phase.VISIBLE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class R16StatusServiceTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate TODAY = LocalDate.of(2026, 6, 11);
  private static final YearMonth JUNE = YearMonth.of(2026, 6);
  private static final YearMonth JULY = YearMonth.of(2026, 7);

  private final R16FlowCalculationService flowCalculationService =
      mock(R16FlowCalculationService.class);
  private final R16PhaseCalculator phaseCalculator = mock(R16PhaseCalculator.class);
  private final Clock clock = Clock.fixed(TODAY.atStartOfDay(TALLINN).toInstant(), TALLINN);

  private final R16StatusService service =
      new R16StatusService(flowCalculationService, phaseCalculator, clock);

  @Test
  void returnsPerFundPhaseFlowsAndSuppressionStatus() {
    R16FundFlow tuk75Flow = flow(TUK75);
    R16FundFlow tuv100Flow = flow(TUV100);
    given(flowCalculationService.calculateMonthsFlows(TUK75, JUNE, TODAY))
        .willReturn(Optional.of(tuk75Flow));
    given(flowCalculationService.calculateMonthsFlows(TUK00, JUNE, TODAY))
        .willReturn(Optional.empty());
    given(flowCalculationService.calculateMonthsFlows(TUV100, JUNE, TODAY))
        .willReturn(Optional.of(tuv100Flow));
    given(phaseCalculator.phaseFor(tuk75Flow, TODAY)).willReturn(ACTIVE);
    given(phaseCalculator.phaseFor(null, TODAY)).willReturn(IGNORE);
    given(phaseCalculator.phaseFor(tuv100Flow, TODAY)).willReturn(IGNORE);
    given(phaseCalculator.isSuppressedByR45(tuk75Flow)).willReturn(false);
    given(phaseCalculator.isSuppressedByR45(tuv100Flow)).willReturn(true);

    assertThat(service.status())
        .containsExactly(
            new R16FundStatus(
                TUK75,
                ACTIVE,
                new BigDecimal("1000"),
                new BigDecimal("500"),
                new BigDecimal("1200"),
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2026, 6, 8),
                false),
            new R16FundStatus(TUK00, IGNORE, null, null, null, null, null, null, false),
            new R16FundStatus(
                TUV100,
                IGNORE,
                new BigDecimal("1000"),
                new BigDecimal("500"),
                new BigDecimal("1200"),
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2026, 6, 8),
                true));
  }

  @Test
  void afterThisMonthsPaymentWindowClosesNextMonthsR16IsShown() {
    R16FundFlow julyFlow = flow(TUK75);
    given(phaseCalculator.isPaymentWindowOver(JUNE, TODAY)).willReturn(true);
    given(flowCalculationService.calculateMonthsFlows(TUK75, JULY, TODAY))
        .willReturn(Optional.of(julyFlow));
    given(phaseCalculator.phaseFor(julyFlow, TODAY)).willReturn(VISIBLE);
    given(phaseCalculator.phaseFor(null, TODAY)).willReturn(IGNORE);

    assertThat(service.status())
        .extracting(R16FundStatus::fund, R16FundStatus::phase)
        .containsExactly(tuple(TUK75, VISIBLE), tuple(TUK00, IGNORE), tuple(TUV100, IGNORE));
  }

  @Test
  void thisMonthsR16IsMissingFromTheFirstOfTheMonthWhileItIsNotLoaded() {
    LocalDate firstOfJune = LocalDate.of(2026, 6, 1);
    given(flowCalculationService.newestLoadedPaymentMonth())
        .willReturn(Optional.of(YearMonth.of(2026, 2)));

    assertThat(serviceOn(firstOfJune.atStartOfDay(TALLINN).toInstant()).missingThisMonthsR16())
        .contains(new MissingThisMonthsR16(JUNE, YearMonth.of(2026, 2)));
  }

  @Test
  void thisMonthIsTallinnsMonthWhileUtcIsStillOnThePreviousMonth() {
    Instant firstOfJulyInTallinnLastOfJuneInUtc = Instant.parse("2026-06-30T22:30:00Z");

    assertThat(serviceOn(firstOfJulyInTallinnLastOfJuneInUtc).missingThisMonthsR16())
        .contains(new MissingThisMonthsR16(JULY));
  }

  @Test
  void thisMonthsR16IsMissingWithNoEarlierMonthWhenNoR16WasEverLoaded() {
    given(flowCalculationService.isLoaded(JUNE)).willReturn(false);
    given(phaseCalculator.isPaymentWindowOver(JUNE, TODAY)).willReturn(false);
    given(flowCalculationService.newestLoadedPaymentMonth()).willReturn(Optional.empty());

    assertThat(service.missingThisMonthsR16()).contains(new MissingThisMonthsR16(JUNE));
  }

  @Test
  void nothingIsMissingOnceThisMonthsR16IsLoaded() {
    given(flowCalculationService.isLoaded(JUNE)).willReturn(true);
    given(phaseCalculator.isPaymentWindowOver(JUNE, TODAY)).willReturn(false);

    assertThat(service.missingThisMonthsR16()).isEmpty();
  }

  @Test
  void nothingIsMissingAfterThisMonthsPaymentWindowCloses() {
    given(flowCalculationService.isLoaded(JUNE)).willReturn(false);
    given(phaseCalculator.isPaymentWindowOver(JUNE, TODAY)).willReturn(true);

    assertThat(service.missingThisMonthsR16()).isEmpty();
  }

  private R16StatusService serviceOn(Instant instant) {
    return new R16StatusService(
        flowCalculationService, phaseCalculator, Clock.fixed(instant, ZoneOffset.UTC));
  }

  private static R16FundFlow flow(TulevaFund fund) {
    return new R16FundFlow(
        fund,
        new BigDecimal("1000"),
        new BigDecimal("500"),
        new BigDecimal("1200"),
        LocalDate.of(2026, 6, 1),
        LocalDate.of(2026, 6, 15),
        LocalDate.of(2026, 6, 8),
        new BigDecimal("800"),
        new BigDecimal("400"));
  }
}
