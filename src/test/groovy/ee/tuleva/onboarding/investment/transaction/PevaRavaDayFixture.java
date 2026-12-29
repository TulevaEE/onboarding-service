package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.context.annotation.FilterType.REGEX;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.BankStatementBalances;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.epis.EpisReportSummary;
import ee.tuleva.onboarding.investment.epis.EpisReportSummaryRepository;
import ee.tuleva.onboarding.investment.epis.EpisReportUploadRepository;
import ee.tuleva.onboarding.investment.epis.EpisUploadFixture;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycleEntity;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycleRepository;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.investment.position.AccountType;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.ledger.TradeSettlementBookings;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;

@RequiredArgsConstructor
class PevaRavaDayFixture {

  static final String WORLD_FUND = "IE00BFG1TM61";
  static final String AMUNDI_ETF = "IE000QWCYQT0";
  static final String XTRACKERS_ETF = "IE000I9HGDZ3";
  static final String EMERGING_FUND = "IE00BKPTWY98";
  static final LocalDate POSITION_DATE = LocalDate.of(2026, 12, 28);
  static final LocalDate TRADE_DAY_AN_INDEX_FUND_SALE_MISSES_THE_EXECUTION =
      LocalDate.of(2026, 12, 29);
  static final LocalDate EXECUTION = LocalDate.of(2027, 1, 4);

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate MODEL = LocalDate.of(2026, 10, 1);

  private final SettableClock clock;
  private final TransactionPreparationService preparation;
  private final TransactionCommandRepository commandRepository;
  private final TransactionBatchRepository batchRepository;
  private final FundPositionRepository positionRepository;
  private final ModelPortfolioAllocationRepository allocationRepository;
  private final FundLimitRepository fundLimitRepository;
  private final PositionLimitRepository positionLimitRepository;
  private final PevaRavaCycleRepository cycleRepository;
  private final EpisReportSummaryRepository summaryRepository;
  private final EpisReportUploadRepository uploadRepository;
  private final InvestmentReportRepository reportRepository;

  @TestConfiguration
  @Import(PevaRavaDayFixture.class)
  @ComponentScan(
      basePackages = "ee.tuleva.onboarding",
      useDefaultFilters = false,
      includeFilters =
          @ComponentScan.Filter(
              type = REGEX,
              pattern = {
                "ee\\.tuleva\\.onboarding\\.investment\\.transaction\\.(TransactionPreparationService"
                    + "|TransactionInputService|PevaRavaForecastReader|R16OutflowReader"
                    + "|PendingOrderImpactService|FundFillBookingReader|PositionAssembler"
                    + "|UnsettledTradeReader"
                    + "|UnitReceivableReader|TransactionParameterLoader|SameDayCashReader"
                    + "|TradeSettlementsInTheBalanceReader|GatewayNetting|UnitRegisterCashFlows"
                    + "|InstrumentTradingSettings|ModeSuggester|PreTradeChecks|Draft\\w+"
                    + "|OrderDuplicates|CalculationInputReader|TransactionOrderFactory|OrderRouter"
                    + "|SettlementDateCalculator|PreTradeCheckGate)",
                "ee\\.tuleva\\.onboarding\\.investment\\.transaction\\.calculation\\.TradeCalculationEngine",
                "ee\\.tuleva\\.onboarding\\.investment\\.epis\\.(SettlementTimingWarningService"
                    + "|PevaRavaPeriodService|PevaRavaFlowService|OwnFundNavProvider"
                    + "|R45ReportService|R16FlowCalculationService|R16PhaseCalculator)",
                "ee\\.tuleva\\.onboarding\\.investment\\.epis\\.parser\\.(R45ReportParser|EpisCsvParser)",
                "ee\\.tuleva\\.onboarding\\.investment\\.calendar\\.\\w+Calendar",
                "ee\\.tuleva\\.onboarding\\.investment\\.check\\.limit\\.(RecordedOwnershipBasis"
                    + "|OwnershipLimitProvider)",
                "ee\\.tuleva\\.onboarding\\.investment\\.check\\.rebalance\\.(RebalanceWindows"
                    + "|RebalanceTrades|NavWeightsReader)",
                "ee\\.tuleva\\.onboarding\\.investment\\.config\\.(InvestmentParameterRepository"
                    + "|InstrumentTradingExceptions)",
                "ee\\.tuleva\\.onboarding\\.investment\\.fees\\.(FeeAccrualRepository"
                    + "|FeeChargedToFundPolicy)",
                "ee\\.tuleva\\.onboarding\\.instrument\\.(InstrumentReferenceService"
                    + "|InstrumentSnapshotLoader|BenchmarkCategoryProxyRepository|BenchmarkProxyPeriodRepository)",
                "ee\\.tuleva\\.onboarding\\.ledger\\.(NavLedgerRepository"
                    + "|RegistrarCashFlowRepository)",
                "ee\\.tuleva\\.onboarding\\.deadline\\.PublicHolidays"
              }))
  static class Stack {

    @Bean
    SettableClock clock() {
      return new SettableClock();
    }

    @Bean
    BankAccounts bankAccounts() {
      return mock(BankAccounts.class);
    }

    @Bean
    BankStatementBalances bankStatementBalances() {
      return mock(BankStatementBalances.class);
    }

    @Bean
    TradeSettlementBookings tradeSettlementBookings() {
      return mock(TradeSettlementBookings.class);
    }

    @Bean
    FundValueQueries fundValueQueries() {
      return mock(FundValueQueries.class);
    }

    @Bean
    OpenTradeSource noSebTradeList() {
      return mock(OpenTradeSource.class);
    }

    @Bean
    OperationsNotificationService operationsNotificationService() {
      return mock(OperationsNotificationService.class);
    }

    @Bean
    FundNavQueryService aNavOfOneEuro() {
      FundNavQueryService navs = mock(FundNavQueryService.class);
      given(navs.findLatestPublishedNavDateOnOrBefore(anyString(), any()))
          .willReturn(Optional.of(POSITION_DATE));
      given(navs.findPublishedNavPerUnit(anyString(), any()))
          .willReturn(Optional.of(BigDecimal.ONE));
      return navs;
    }

    @Bean
    PositionPriceResolver aPriceOfTenEuros() {
      PositionPriceResolver prices = mock(PositionPriceResolver.class);
      given(prices.resolve(anyString(), any()))
          .willReturn(
              Optional.of(
                  ResolvedPrice.builder()
                      .usedPrice(BigDecimal.TEN)
                      .priceSource(PriceSource.EODHD)
                      .validationStatus(ValidationStatus.OK)
                      .priceDate(POSITION_DATE)
                      .build()));
      return prices;
    }

    @Bean
    TradePrepInputGates openInputGates() {
      TradePrepInputGates gates = mock(TradePrepInputGates.class);
      given(gates.verify(any()))
          .willReturn(
              new GateCheck(
                  List.of(),
                  TradePrepPricingFixture.noResolvedPrices(),
                  List.of(),
                  List.of(),
                  List.of()));
      return gates;
    }
  }

  void atTenInTheMorningOf(LocalDate day) {
    clock.fixAt(day.atTime(10, 0).atZone(TALLINN).toInstant(), TALLINN);
  }

  TransactionCommand calculated(LocalDate day, TransactionMode mode) {
    TransactionCommand command =
        commandRepository.save(
            TransactionCommand.builder()
                .fund(TUK75)
                .mode(mode)
                .asOfDate(day)
                .actor("operator-1")
                .status(CommandStatus.PROCESSING)
                .build());
    preparation.processCommand(command);
    return command;
  }

  TransactionBatch batchOf(TransactionCommand command) {
    return batchRepository.findById(command.getBatchId()).orElseThrow();
  }

  void givenTheWorldFundOverItsThirtyPercentHardLimit(String cash) {
    givenPosition(POSITION_DATE, CASH, "Cash account", null, cash);
    givenPosition(POSITION_DATE, SECURITY, "World fund", WORLD_FUND, "31000000");
    givenPosition(POSITION_DATE, SECURITY, "Amundi ETF", AMUNDI_ETF, "28500000");
    givenPosition(POSITION_DATE, SECURITY, "Xtrackers ETF", XTRACKERS_ETF, "28500000");
    givenPosition(POSITION_DATE, SECURITY, "Emerging fund", EMERGING_FUND, "11400000");
  }

  void givenPosition(
      LocalDate navDate, AccountType type, String name, @Nullable String isin, String marketValue) {
    BigDecimal value = new BigDecimal(marketValue);
    positionRepository.save(
        FundPosition.builder()
            .navDate(navDate)
            .reportDate(navDate.plusDays(1))
            .fund(TUK75)
            .accountType(type)
            .accountName(name)
            .accountId(isin)
            .quantity(type == SECURITY ? value.divide(BigDecimal.TEN) : null)
            .marketPrice(type == SECURITY ? BigDecimal.TEN : null)
            .marketValue(value)
            .currency("EUR")
            .createdAt(clock.instant())
            .updatedAt(clock.instant())
            .build());
  }

  void givenTheModelAndItsLimits() {
    Map.of(
            WORLD_FUND,
            "0.2924",
            AMUNDI_ETF,
            "0.2949",
            XTRACKERS_ETF,
            "0.2949",
            EMERGING_FUND,
            "0.1178")
        .forEach(
            (isin, weight) -> {
              allocationRepository.save(
                  ModelPortfolioAllocation.builder()
                      .fund(TUK75)
                      .effectiveDate(MODEL)
                      .isin(isin)
                      .weight(new BigDecimal(weight))
                      .build());
              positionLimitRepository.save(
                  PositionLimit.builder()
                      .fund(TUK75)
                      .effectiveDate(MODEL)
                      .isin(isin)
                      .softLimitPercent(new BigDecimal("29.65"))
                      .hardLimitPercent(new BigDecimal("30"))
                      .build());
            });
    fundLimitRepository.save(
        FundLimit.builder()
            .fund(TUK75)
            .effectiveDate(MODEL)
            .reserveSoft(new BigDecimal("500000"))
            .reserveHard(new BigDecimal("200000"))
            .minTransaction(new BigDecimal("50000"))
            .build());
  }

  void givenAPevaPayoutOf(String euros) {
    Long cycleId =
        cycleRepository
            .save(
                PevaRavaCycleEntity.builder()
                    .lockDate(LocalDate.of(2026, 11, 30))
                    .execDate(EXECUTION)
                    .build())
            .getId();
    summaryOf(R17_PEVA, cycleId, Map.of("pikUnits", euros, "switchingNetUnits", "0"));
    summaryOf(R21_RAVA, cycleId, Map.of("ravaUnits", "0"));
  }

  private void summaryOf(ReportType type, Long cycleId, Map<String, Object> data) {
    LocalDate uploadDay = LocalDate.of(2026, 12, 4);
    Long uploadId =
        new EpisUploadFixture(reportRepository, uploadRepository)
            .forCycle(type, cycleId, uploadDay)
            .getId();
    summaryRepository.save(
        EpisReportSummary.builder()
            .uploadId(uploadId)
            .reportType(type)
            .reportDate(uploadDay)
            .fund(TUK75)
            .fundIsin(TUK75.getIsin())
            .data(data)
            .build());
  }
}
