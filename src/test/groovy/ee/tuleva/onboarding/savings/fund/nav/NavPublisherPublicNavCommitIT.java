package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  NavPublisher.class,
  SavingsFundPublicNav.class,
  JdbcFundValueRepository.class,
  NavPublisherPublicNavCommitIT.OnTheCalculationDay.class
})
class NavPublisherPublicNavCommitIT {

  @TestConfiguration
  static class OnTheCalculationDay {
    @Bean
    Clock clock() {
      return Clock.fixed(CALCULATED_AT, ZoneId.of("Europe/Tallinn"));
    }
  }

  private static final LocalDate PREVIOUS_NAV_DATE = LocalDate.of(2031, 3, 13);
  private static final LocalDate NAV_DATE = LocalDate.of(2031, 3, 14);
  private static final Instant CALCULATED_AT = Instant.parse("2031-03-17T13:20:00Z");
  private static final String NAV_PER_UNIT = "1.20000";
  private static final String AUM = "900000.00";

  @Autowired private NavPublisher navPublisher;
  @Autowired private NavReportRepository navReportRepository;
  @Autowired private JdbcFundValueRepository fundValues;
  @Autowired private JdbcClient jdbcClient;

  @MockitoBean private NavReportMapper navReportMapper;
  @MockitoBean private NavReportEmailSender navReportEmailSender;
  @MockitoBean private NavNotifier navNotifier;
  @MockitoBean private OperationsNotificationService notificationService;
  @MockitoBean private NavPublicationGate trackingDifferenceGate;
  @MockitoBean private PipelineTracker pipelineTracker;

  @AfterEach
  void removeTheCommittedRows() {
    navReportRepository.deleteAll(
        navReportRepository.findByFundCodeAndNavDateOrderById(TKF100.getCode(), NAV_DATE));
    jdbcClient
        .sql("DELETE FROM index_values WHERE date IN (:dates) AND key IN (:keys)")
        .param("dates", List.of(PREVIOUS_NAV_DATE, NAV_DATE))
        .param("keys", List.of(TKF100.getIsin(), TKF100.getAumKey()))
        .update();
  }

  @Test
  void aTkf100NavThatPassedTheCheck_keepsItsPublicNav_whenTheSlackLineOfItsFailedSebEmailThrows() {
    var result = result();
    given(navReportMapper.map(result)).willReturn(rows());
    given(trackingDifferenceGate.check(TKF100, NAV_DATE)).willReturn(Optional.empty());
    given(navReportEmailSender.send(any(), eq(result))).willReturn(false);
    willThrow(new IllegalStateException("Slack unavailable"))
        .given(notificationService)
        .sendMessage(startsWith("NAV report email failed"), eq(SAVINGS));

    assertThatThrownBy(() -> navPublisher.publish(result))
        .isInstanceOf(IllegalStateException.class);

    assertThat(fundValues.getValueForDate(TKF100.getIsin(), NAV_DATE).map(FundValue::value))
        .hasValueSatisfying(nav -> assertThat(nav).isEqualByComparingTo(NAV_PER_UNIT));
    assertThat(fundValues.getValueForDate(TKF100.getAumKey(), NAV_DATE).map(FundValue::value))
        .hasValueSatisfying(aum -> assertThat(aum).isEqualByComparingTo(AUM));
    assertThat(navReportRepository.existsPublishedByNavDateAndFundCode(NAV_DATE, TKF100.getCode()))
        .isFalse();
  }

  @Test
  void
      aTkf100NavThatPassedTheCheckButTheAnomalyGuardRefuses_leavesNeitherNavNorAum_andStillGoesToSeb() {
    fundValues.save(
        new FundValue(
            TKF100.getIsin(),
            PREVIOUS_NAV_DATE,
            new BigDecimal("0.90000"),
            "TULEVA",
            CALCULATED_AT));
    var result = result();
    given(navReportMapper.map(result)).willReturn(rows());
    given(trackingDifferenceGate.check(TKF100, NAV_DATE)).willReturn(Optional.empty());
    given(navReportEmailSender.send(any(), eq(result))).willReturn(true);

    navPublisher.publish(result);

    assertThat(fundValues.getValueForDate(TKF100.getIsin(), NAV_DATE)).isEmpty();
    assertThat(fundValues.getValueForDate(TKF100.getAumKey(), NAV_DATE)).isEmpty();
    assertThat(navReportRepository.existsPublishedByNavDateAndFundCode(NAV_DATE, TKF100.getCode()))
        .isTrue();
  }

  private static NavCalculationResult result() {
    return NavCalculationResult.builder()
        .fund(TKF100)
        .calculationDate(LocalDate.of(2031, 3, 17))
        .positionReportDate(NAV_DATE)
        .priceDate(NAV_DATE)
        .navPerUnit(new BigDecimal(NAV_PER_UNIT))
        .aum(new BigDecimal(AUM))
        .calculatedAt(CALCULATED_AT)
        .securitiesDetail(List.of())
        .build();
  }

  private static List<NavReportRow> rows() {
    return List.of(
        NavReportRow.builder()
            .navDate(NAV_DATE)
            .fundCode(TKF100.getCode())
            .accountType("UNITS")
            .accountName("Total outstanding units:")
            .quantity(new BigDecimal("750000.000"))
            .marketPrice(new BigDecimal(NAV_PER_UNIT))
            .marketValue(new BigDecimal(AUM))
            .build(),
        NavReportRow.builder()
            .navDate(NAV_DATE)
            .fundCode(TKF100.getCode())
            .accountType("NAV")
            .accountName("Net Asset Value")
            .quantity(BigDecimal.ONE)
            .marketPrice(new BigDecimal(NAV_PER_UNIT))
            .marketValue(new BigDecimal(NAV_PER_UNIT))
            .build());
  }
}
