package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.currency.Currency.EUR;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.BIG_DECIMAL;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

@DataJpaTest
class NavReportRepositoryTest {

  @Autowired private NavReportRepository navReportRepository;

  @Test
  void savesRowWithoutExplicitCreatedAt() {
    var row =
        NavReportRow.builder()
            .navDate(LocalDate.of(2026, 3, 17))
            .fundCode("TKF100")
            .accountType("CASH")
            .accountName("Cash account in SEB Pank")
            .accountId("EE0000003283")
            .quantity(new BigDecimal("100.00"))
            .marketPrice(new BigDecimal("1.00"))
            .marketValue(new BigDecimal("100.00"))
            .calculationId(UUID.randomUUID())
            .build();

    var saved = navReportRepository.save(row);

    assertThat(saved.getId()).isNotNull();
    assertThat(saved.getCurrency()).isEqualTo(EUR);
  }

  @Test
  void replaceByNavDateAndFundCode_overwritesUnpublishedRows() {
    var navDate = LocalDate.of(2026, 4, 22);
    var calcId1 = UUID.randomUUID();
    var first =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TUK75")
            .accountType("SECURITY")
            .accountName("iShares Developed World Screened Index Fund")
            .accountId("IE00BFG1TM61")
            .quantity(new BigDecimal("8132235.65"))
            .marketPrice(new BigDecimal("35.15467"))
            .marketValue(new BigDecimal("285886060.64"))
            .calculationId(calcId1)
            .build();

    navReportRepository.replaceByNavDateAndFundCode(navDate, "TUK75", List.of(first));

    var calcId2 = UUID.randomUUID();
    var second =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TUK75")
            .accountType("SECURITY")
            .accountName("iShares Developed World Screened Index Fund")
            .accountId("IE00BFG1TM61")
            .quantity(new BigDecimal("8132235.65"))
            .marketPrice(new BigDecimal("35.47140"))
            .marketValue(new BigDecimal("288461783.64"))
            .calculationId(calcId2)
            .build();

    navReportRepository.replaceByNavDateAndFundCode(navDate, "TUK75", List.of(second));
    navReportRepository.markAsPublished(calcId2);

    var rows = navReportRepository.findLatestByNavDateAndFundCode(navDate, "TUK75");
    assertThat(rows)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.getMarketPrice()).isEqualByComparingTo("35.47140");
              assertThat(r.getMarketValue()).isEqualByComparingTo("288461783.64");
              assertThat(r.getCalculationId()).isEqualTo(calcId2);
            });
  }

  @Test
  void replaceByNavDateAndFundCode_preservesPublishedRows() {
    var navDate = LocalDate.of(2026, 4, 22);
    var calcId1 = UUID.randomUUID();
    var published =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TKF100")
            .accountType("SECURITY")
            .accountName("iShares Fund")
            .accountId("IE00BFG1TM61")
            .quantity(new BigDecimal("100.00"))
            .marketPrice(new BigDecimal("10.00"))
            .marketValue(new BigDecimal("1000.00"))
            .calculationId(calcId1)
            .build();

    navReportRepository.replaceByNavDateAndFundCode(navDate, "TKF100", List.of(published));
    navReportRepository.markAsPublished(calcId1);

    var calcId2 = UUID.randomUUID();
    var recalculated =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TKF100")
            .accountType("SECURITY")
            .accountName("iShares Fund")
            .accountId("IE00BFG1TM61")
            .quantity(new BigDecimal("100.00"))
            .marketPrice(new BigDecimal("11.00"))
            .marketValue(new BigDecimal("1100.00"))
            .calculationId(calcId2)
            .build();

    navReportRepository.replaceByNavDateAndFundCode(navDate, "TKF100", List.of(recalculated));

    var latestPublished = navReportRepository.findLatestByNavDateAndFundCode(navDate, "TKF100");
    assertThat(latestPublished)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.getCalculationId()).isEqualTo(calcId1);
              assertThat(r.getMarketPrice()).isEqualByComparingTo("10.00");
            });

    var allRows = navReportRepository.findAll();
    var tkf100Rows =
        allRows.stream()
            .filter(r -> "TKF100".equals(r.getFundCode()) && navDate.equals(r.getNavDate()))
            .toList();
    assertThat(tkf100Rows).hasSize(2);

    navReportRepository.markAsPublished(calcId2);
    var latestAfterPublish = navReportRepository.findLatestByNavDateAndFundCode(navDate, "TKF100");
    assertThat(latestAfterPublish)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.getCalculationId()).isEqualTo(calcId2);
              assertThat(r.getMarketPrice()).isEqualByComparingTo("11.00");
            });
  }

  @Test
  void
      aRerunOfADatePublishedBeforeTheInstrumentWasRenamed_replacesItsRowByIsinInsteadOfAddingASecond() {
    var navDate = LocalDate.of(2026, 12, 11);
    var beforeTheRename = UUID.randomUUID();
    navReportRepository.replaceByNavDateAndFundCode(
        navDate,
        "TKF100",
        List.of(
            securityRow(
                navDate,
                beforeTheRename,
                "iShares Developed World Screened Index Fund",
                "1000.00")));
    navReportRepository.markAsPublished(beforeTheRename);

    var rerunAfterTheRename = UUID.randomUUID();
    navReportRepository.replaceByNavDateAndFundCode(
        navDate,
        "TKF100",
        List.of(
            securityRow(
                navDate,
                rerunAfterTheRename,
                "iShares Developed World Screened Index Fund (IE)",
                "1100.00")));
    navReportRepository.markAsPublished(rerunAfterTheRename);

    assertThat(navReportRepository.findLatestByNavDateAndFundCode(navDate, "TKF100"))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getAccountId()).isEqualTo("IE00BFG1TM61");
              assertThat(row.getAccountName())
                  .isEqualTo("iShares Developed World Screened Index Fund (IE)");
              assertThat(row.getCalculationId()).isEqualTo(rerunAfterTheRename);
            });
    assertThat(
            navReportRepository.sumPublishedMarketValueByAccountType("TKF100", navDate, "SECURITY"))
        .isEqualByComparingTo("1100.00");
  }

  @Test
  void markAsPublished_setsPublishedAt() {
    var navDate = LocalDate.of(2026, 4, 22);
    var calcId = UUID.randomUUID();
    var row =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TKF100")
            .accountType("CASH")
            .accountName("Cash")
            .quantity(new BigDecimal("100.00"))
            .marketPrice(new BigDecimal("1.00"))
            .marketValue(new BigDecimal("100.00"))
            .calculationId(calcId)
            .build();

    navReportRepository.save(row);
    assertThat(row.getPublishedAt()).isNull();

    navReportRepository.markAsPublished(calcId);

    var found = navReportRepository.findLatestByNavDateAndFundCode(navDate, "TKF100");
    assertThat(found).singleElement().satisfies(r -> assertThat(r.getPublishedAt()).isNotNull());
  }

  @Test
  void existsPublishedByNavDateAndFundCode_returnsFalseForUnpublished() {
    var navDate = LocalDate.of(2026, 4, 22);
    var row =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TKF100")
            .accountType("CASH")
            .accountName("Cash")
            .quantity(new BigDecimal("100.00"))
            .marketPrice(new BigDecimal("1.00"))
            .marketValue(new BigDecimal("100.00"))
            .calculationId(UUID.randomUUID())
            .build();

    navReportRepository.save(row);

    assertThat(navReportRepository.existsPublishedByNavDateAndFundCode(navDate, "TKF100"))
        .isFalse();
  }

  @Test
  void existsPublishedByNavDateAndFundCode_returnsTrueForPublished() {
    var navDate = LocalDate.of(2026, 4, 22);
    var calcId = UUID.randomUUID();
    var row =
        NavReportRow.builder()
            .navDate(navDate)
            .fundCode("TKF100")
            .accountType("CASH")
            .accountName("Cash")
            .quantity(new BigDecimal("100.00"))
            .marketPrice(new BigDecimal("1.00"))
            .marketValue(new BigDecimal("100.00"))
            .calculationId(calcId)
            .build();

    navReportRepository.save(row);
    navReportRepository.markAsPublished(calcId);

    assertThat(navReportRepository.existsPublishedByNavDateAndFundCode(navDate, "TKF100")).isTrue();
  }

  @Test
  void findPublishedNavPerUnit_ignoresANewerUnpublishedCalculation() {
    var navDate = LocalDate.of(2026, 8, 27);
    var publishedCalculation = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, publishedCalculation, "1.40660000", null));
    navReportRepository.markAsPublished(publishedCalculation);

    navReportRepository.save(navRow(navDate, UUID.randomUUID(), "1.50000000", null));

    assertThat(navReportRepository.findPublishedNavPerUnit(navDate, "TKF100", "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("1.4066");
  }

  @Test
  void findPublishedNavPerUnit_picksTheMostRecentlyPublishedNotTheHighestId() {
    var navDate = LocalDate.of(2026, 8, 27);
    // A backdated recalculation is saved first and published last, so id order and publication
    // order disagree. The NAV that actually went out is the one published last.
    navReportRepository.save(
        navRow(navDate, UUID.randomUUID(), "1.40660000", Instant.parse("2026-08-28T12:00:00Z")));
    navReportRepository.save(
        navRow(navDate, UUID.randomUUID(), "1.39000000", Instant.parse("2026-08-28T09:00:00Z")));

    assertThat(navReportRepository.findPublishedNavPerUnit(navDate, "TKF100", "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("1.4066");
  }

  @Test
  void findPublishedNavPerUnit_returnsEmptyWhenNothingIsPublishedYet() {
    var navDate = LocalDate.of(2026, 8, 27);
    navReportRepository.save(navRow(navDate, UUID.randomUUID(), "1.40660000", null));

    assertThat(navReportRepository.findPublishedNavPerUnit(navDate, "TKF100", "NAV")).isEmpty();
  }

  // The fee base a fee was charged on is the one the published NAV carried. An ad-hoc
  // recalculation that never went out must not become the yardstick the accrual is measured
  // against, or a bad unpublished run reads as a correct fee base and a correct one as wrong.
  @Test
  void sumPublishedCalculationMarketValueByAccountTypes_ignoresANewerUnpublishedCalculation() {
    var navDate = LocalDate.of(2026, 9, 1);
    var publishedCalculation = UUID.randomUUID();
    navReportRepository.save(
        componentRow(navDate, publishedCalculation, "SECURITY", "16113135.38"));
    navReportRepository.save(
        componentRow(navDate, publishedCalculation, "LIABILITY", "-100000.00"));
    navReportRepository.markAsPublished(publishedCalculation);

    var unpublishedCalculation = UUID.randomUUID();
    navReportRepository.save(
        componentRow(navDate, unpublishedCalculation, "SECURITY", "16040828.63"));

    assertThat(
            navReportRepository.sumPublishedCalculationMarketValueByAccountTypes(
                "TKF100", navDate, List.of("SECURITY", "CASH", "RECEIVABLES", "LIABILITY")))
        .isEqualByComparingTo("16013135.38");
  }

  @Test
  void sumPublishedCalculationMarketValueByAccountTypes_picksTheMostRecentlyPublished() {
    var navDate = LocalDate.of(2026, 9, 1);
    navReportRepository.save(
        componentRow(
            navDate,
            UUID.randomUUID(),
            "SECURITY",
            "16013135.38",
            Instant.parse("2026-09-02T12:00:00Z")));
    navReportRepository.save(
        componentRow(
            navDate,
            UUID.randomUUID(),
            "SECURITY",
            "15900000.00",
            Instant.parse("2026-09-02T09:00:00Z")));

    assertThat(
            navReportRepository.sumPublishedCalculationMarketValueByAccountTypes(
                "TKF100", navDate, List.of("SECURITY", "CASH", "RECEIVABLES", "LIABILITY")))
        .isEqualByComparingTo("16013135.38");
  }

  @Test
  void sumLatestCalculationMarketValueByAccountTypes_readsARevisionWrittenAfterThePublishedNav() {
    var navDate = LocalDate.of(2026, 12, 3);
    var publishedCalculation = UUID.randomUUID();
    navReportRepository.save(
        componentRow(navDate, publishedCalculation, "SECURITY", "22873456.96"));
    navReportRepository.markAsPublished(publishedCalculation);

    var revision = UUID.randomUUID();
    navReportRepository.save(componentRow(navDate, revision, "SECURITY", "22952291.66"));
    navReportRepository.save(componentRow(navDate, revision, "LIABILITY", "-100000.00"));

    assertThat(
            navReportRepository.sumLatestCalculationMarketValueByAccountTypes(
                "TKF100", navDate, List.of("SECURITY", "CASH", "RECEIVABLES", "LIABILITY")))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("22852291.66");
  }

  @Test
  void sumLatestCalculationMarketValueByAccountTypes_readsAnUnsentRevisionAfterAReleasedOne() {
    var navDate = LocalDate.of(2026, 12, 3);
    var original = UUID.randomUUID();
    navReportRepository.save(componentRow(navDate, original, "SECURITY", "22873456.96"));
    navReportRepository.markAsPublished(original);
    var releasedRevision = UUID.randomUUID();
    navReportRepository.save(componentRow(navDate, releasedRevision, "SECURITY", "22860000.00"));
    navReportRepository.markAsPublished(releasedRevision);

    navReportRepository.save(componentRow(navDate, UUID.randomUUID(), "SECURITY", "22852291.66"));

    assertThat(
            navReportRepository.sumLatestCalculationMarketValueByAccountTypes(
                "TKF100", navDate, List.of("SECURITY", "CASH", "RECEIVABLES", "LIABILITY")))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("22852291.66");
  }

  @Test
  void sumLatestCalculationMarketValueByAccountTypes_isEmptyForADateWithoutACalculation() {
    assertThat(
            navReportRepository.sumLatestCalculationMarketValueByAccountTypes(
                "TKF100",
                LocalDate.of(2026, 12, 3),
                List.of("SECURITY", "CASH", "RECEIVABLES", "LIABILITY")))
        .isEmpty();
  }

  @Test
  void findLatestNavPerUnit_readsTheCalculationBeingGatedBeforeItIsPublished() {
    var navDate = LocalDate.of(2026, 8, 27);
    var publishedCalculation = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, publishedCalculation, "1.40660000", null));
    navReportRepository.markAsPublished(publishedCalculation);

    navReportRepository.save(navRow(navDate, UUID.randomUUID(), "1.50000000", null));

    assertThat(navReportRepository.findLatestNavPerUnit(navDate, "TKF100", "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("1.5000");
  }

  @Test
  void findLatestPublishedNavDateByFundOnOrBefore_skipsADateWhoseCalculationNeverWentOut() {
    var monthEnd = LocalDate.of(2026, 5, 29);
    var dayBefore = monthEnd.minusDays(1);
    var publishedCalculation = UUID.randomUUID();
    navReportRepository.save(navRow(dayBefore, publishedCalculation, "1.40000000", null));
    navReportRepository.markAsPublished(publishedCalculation);
    navReportRepository.save(navRow(monthEnd, UUID.randomUUID(), "1.41000000", null));

    assertThat(navReportRepository.findLatestPublishedNavDateByFundOnOrBefore("TKF100", monthEnd))
        .hasValue(dayBefore);
  }

  @Test
  void findLatestPublishedNavDateByFundOnOrBefore_skipsEveryHeldDateBackToTheLatestOneSebHas() {
    var sentFriday = UUID.randomUUID();
    navReportRepository.save(navRow(LocalDate.of(2026, 11, 20), sentFriday, "1.40000000", null));
    navReportRepository.markAsPublished(sentFriday);
    navReportRepository.save(
        navRow(LocalDate.of(2026, 11, 23), UUID.randomUUID(), "1.41000000", null));
    navReportRepository.save(
        navRow(LocalDate.of(2026, 11, 24), UUID.randomUUID(), "1.42000000", null));

    assertThat(
            navReportRepository.findLatestPublishedNavDateByFundOnOrBefore(
                "TKF100", LocalDate.of(2026, 11, 25)))
        .hasValue(LocalDate.of(2026, 11, 20));
  }

  @Test
  void findLatestPublishedNavDateByFundOnOrBefore_isEmptyWhenNothingWasEverPublished() {
    var monthEnd = LocalDate.of(2026, 5, 29);
    navReportRepository.save(navRow(monthEnd, UUID.randomUUID(), "1.41000000", null));

    assertThat(navReportRepository.findLatestPublishedNavDateByFundOnOrBefore("TKF100", monthEnd))
        .isEmpty();
  }

  @Test
  void anUnreleasedRevisionLeavesTheNavSebHasInPlaceUntilItIsPublished() {
    var navDate = LocalDate.of(2026, 11, 23);
    var sent = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, sent, "1.40660000", null));
    navReportRepository.markAsPublished(sent);
    var revision = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, revision, "1.41000000", null));

    assertThat(navReportRepository.findPublishedNavPerUnit(navDate, "TKF100", "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("1.4066");
    assertThat(navReportRepository.findLatestCalculationId("TKF100", navDate)).hasValue(revision);

    navReportRepository.markAsPublished(revision);

    assertThat(navReportRepository.findPublishedNavPerUnit(navDate, "TKF100", "NAV"))
        .get(as(BIG_DECIMAL))
        .isEqualByComparingTo("1.4100");
  }

  @Test
  void findLatestCalculationId_isEmptyWhenTheDateHasNoCalculation() {
    assertThat(navReportRepository.findLatestCalculationId("TKF100", LocalDate.of(2026, 11, 23)))
        .isEmpty();
  }

  @Test
  void findTheDatesRowsForUpdate_returnsEveryCalculationOfThatFundAndDateOnly() {
    var navDate = LocalDate.of(2026, 11, 23);
    var first = UUID.randomUUID();
    var second = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, first, "1.40660000", null));
    navReportRepository.save(componentRow(navDate, first, "SECURITY", "1000.00"));
    navReportRepository.save(navRow(navDate, second, "1.50000000", null));
    navReportRepository.save(navRow(navDate.minusDays(1), UUID.randomUUID(), "1.39000000", null));

    assertThat(navReportRepository.findTheDatesRowsForUpdate("TKF100", navDate))
        .extracting(NavReportRow::getCalculationId)
        .containsExactly(first, first, second);
  }

  @Test
  void findTheDatesRowsForUpdateAfterAReplacementInProgress_returnsTheRowsAReplacementLeft() {
    var navDate = LocalDate.of(2026, 11, 23);
    navReportRepository.save(navRow(navDate, UUID.randomUUID(), "1.40660000", null));
    var replacement = UUID.randomUUID();
    navReportRepository.replaceByNavDateAndFundCode(
        navDate, "TKF100", List.of(navRow(navDate, replacement, "1.40660000", null)));

    assertThat(
            navReportRepository.findTheDatesRowsForUpdateAfterAReplacementInProgress(
                "TKF100", navDate))
        .extracting(NavReportRow::getCalculationId)
        .containsExactly(replacement);
  }

  @Test
  void findByFundCodeAndNavDateOrderById_returnsEveryCalculationOfThatFundAndDateInOrder() {
    var navDate = LocalDate.of(2026, 11, 23);
    var calculation = UUID.randomUUID();
    var units = navReportRepository.save(navRow(navDate, calculation, "1.40660000", null));
    var security =
        navReportRepository.save(componentRow(navDate, calculation, "SECURITY", "1000.00"));
    var newer = navReportRepository.save(navRow(navDate, UUID.randomUUID(), "1.50000000", null));
    navReportRepository.save(navRow(navDate.minusDays(1), UUID.randomUUID(), "1.39000000", null));

    assertThat(navReportRepository.findByFundCodeAndNavDateOrderById("TKF100", navDate))
        .extracting(NavReportRow::getId)
        .containsExactly(units.getId(), security.getId(), newer.getId());
  }

  @Test
  void isOvertakenOnceTheDateIsLocked_isFalseForTheDatesLatestUnsentCalculation() {
    var navDate = LocalDate.of(2026, 11, 23);
    var latest = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, latest, "1.40660000", null));

    assertThat(navReportRepository.isOvertakenOnceTheDateIsLocked("TKF100", navDate, latest))
        .isFalse();
  }

  @Test
  void isOvertakenOnceTheDateIsLocked_isTrueOnceANewerCalculationReplacedIt() {
    var navDate = LocalDate.of(2026, 11, 23);
    var replaced = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, replaced, "1.40660000", null));
    navReportRepository.replaceByNavDateAndFundCode(
        navDate, "TKF100", List.of(navRow(navDate, UUID.randomUUID(), "1.41000000", null)));

    assertThat(navReportRepository.isOvertakenOnceTheDateIsLocked("TKF100", navDate, replaced))
        .isTrue();
  }

  @Test
  void isOvertakenOnceTheDateIsLocked_isTrueOnceTheDateWasReleased() {
    var navDate = LocalDate.of(2026, 11, 23);
    var calculation = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, calculation, "1.40660000", null));
    navReportRepository.markAsPublished(calculation);

    assertThat(navReportRepository.isOvertakenOnceTheDateIsLocked("TKF100", navDate, calculation))
        .isTrue();
  }

  @Test
  void isReleasedOrReplacedOnceTheDateIsLocked_isFalseForARecalculationOfADateSebHas() {
    var navDate = LocalDate.of(2026, 11, 23);
    var sent = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, sent, "1.40660000", null));
    navReportRepository.markAsPublished(sent);
    var recalculation = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, recalculation, "1.41000000", null));

    assertThat(
            navReportRepository.isReleasedOrReplacedOnceTheDateIsLocked(
                "TKF100", navDate, recalculation))
        .isFalse();
  }

  @Test
  void isReleasedOrReplacedOnceTheDateIsLocked_isTrueOnceThatCalculationWasReleased() {
    var navDate = LocalDate.of(2026, 11, 23);
    var released = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, released, "1.40660000", null));
    navReportRepository.markAsPublished(released);

    assertThat(
            navReportRepository.isReleasedOrReplacedOnceTheDateIsLocked(
                "TKF100", navDate, released))
        .isTrue();
  }

  @Test
  void isReleasedOrReplacedOnceTheDateIsLocked_isTrueOnceANewerCalculationReplacedIt() {
    var navDate = LocalDate.of(2026, 11, 23);
    var replaced = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, replaced, "1.40660000", null));
    navReportRepository.replaceByNavDateAndFundCode(
        navDate, "TKF100", List.of(navRow(navDate, UUID.randomUUID(), "1.41000000", null)));

    assertThat(
            navReportRepository.isReleasedOrReplacedOnceTheDateIsLocked(
                "TKF100", navDate, replaced))
        .isTrue();
  }

  @Test
  void findLatestUnsentUnitsRow_readsTheUnitsRowOfTheDatesLatestUnsentCalculation() {
    var navDate = LocalDate.of(2026, 11, 23);
    var sent = UUID.randomUUID();
    navReportRepository.save(unitsRow(navDate, sent, "1.40000000", "16000000.00"));
    navReportRepository.markAsPublished(sent);
    navReportRepository.save(unitsRow(navDate, UUID.randomUUID(), "1.40660000", "16010000.00"));
    var latestUnsent = UUID.randomUUID();
    navReportRepository.save(componentRow(navDate, latestUnsent, "SECURITY", "1000.00"));
    navReportRepository.save(unitsRow(navDate, latestUnsent, "1.41000000", "16020000.00"));
    navReportRepository.save(
        unitsRow(navDate.minusDays(1), UUID.randomUUID(), "1.39000000", "15990000.00"));

    assertThat(navReportRepository.findLatestUnsentUnitsRow("TKF100", navDate))
        .hasValueSatisfying(
            row -> {
              assertThat(row.getCalculationId()).isEqualTo(latestUnsent);
              assertThat(row.getMarketPrice()).isEqualByComparingTo("1.41");
              assertThat(row.getMarketValue()).isEqualByComparingTo("16020000.00");
            });
  }

  @Test
  void findLatestUnsentUnitsRow_isEmptyWhenEveryCalculationOfTheDateWasSent() {
    var navDate = LocalDate.of(2026, 11, 23);
    var sent = UUID.randomUUID();
    navReportRepository.save(unitsRow(navDate, sent, "1.40000000", "16000000.00"));
    navReportRepository.markAsPublished(sent);

    assertThat(navReportRepository.findLatestUnsentUnitsRow("TKF100", navDate)).isEmpty();
  }

  @Test
  void findLatestSentNavRowBefore_skipsAnEarlierDateSebNeverGot() {
    var sentFriday = UUID.randomUUID();
    navReportRepository.save(navRow(LocalDate.of(2026, 11, 20), sentFriday, "1.40000000", null));
    navReportRepository.markAsPublished(sentFriday);
    navReportRepository.save(
        navRow(LocalDate.of(2026, 11, 23), UUID.randomUUID(), "1.41000000", null));

    assertThat(navReportRepository.findLatestSentNavRowBefore("TKF100", LocalDate.of(2026, 11, 24)))
        .hasValueSatisfying(
            row -> {
              assertThat(row.getNavDate()).isEqualTo(LocalDate.of(2026, 11, 20));
              assertThat(row.getMarketPrice()).isEqualByComparingTo("1.40");
            });
  }

  @Test
  void findLatestSentNavRowBefore_takesTheLatestEarlierDate_notAnOlderDateRevisedSince() {
    navReportRepository.save(
        navRow(
            LocalDate.of(2026, 11, 19),
            UUID.randomUUID(),
            "1.39000000",
            Instant.parse("2026-11-23T12:00:00Z")));
    navReportRepository.save(
        navRow(
            LocalDate.of(2026, 11, 20),
            UUID.randomUUID(),
            "1.40000000",
            Instant.parse("2026-11-23T09:00:00Z")));

    assertThat(navReportRepository.findLatestSentNavRowBefore("TKF100", LocalDate.of(2026, 11, 23)))
        .hasValueSatisfying(
            row -> {
              assertThat(row.getNavDate()).isEqualTo(LocalDate.of(2026, 11, 20));
              assertThat(row.getMarketPrice()).isEqualByComparingTo("1.40");
            });
  }

  @Test
  void findLatestSentNavRowBefore_readsTheRevisionOfThatDateSebGotLast() {
    var navDate = LocalDate.of(2026, 11, 20);
    navReportRepository.save(
        navRow(navDate, UUID.randomUUID(), "1.40660000", Instant.parse("2026-11-23T12:00:00Z")));
    navReportRepository.save(
        navRow(navDate, UUID.randomUUID(), "1.40000000", Instant.parse("2026-11-23T09:00:00Z")));

    assertThat(navReportRepository.findLatestSentNavRowBefore("TKF100", navDate.plusDays(3)))
        .hasValueSatisfying(row -> assertThat(row.getMarketPrice()).isEqualByComparingTo("1.4066"));
  }

  @Test
  void findLatestSentNavRowBefore_isEmptyWhenOnlyTheDateItselfOrAnotherFundWasSent() {
    var navDate = LocalDate.of(2026, 11, 23);
    var sent = UUID.randomUUID();
    navReportRepository.save(navRow(navDate, sent, "1.41000000", null));
    navReportRepository.markAsPublished(sent);
    navReportRepository.save(
        NavReportRow.builder()
            .navDate(navDate.minusDays(3))
            .fundCode("TUK75")
            .accountType("NAV")
            .accountName("Net Asset Value")
            .marketPrice(new BigDecimal("1.20000"))
            .marketValue(new BigDecimal("1000000.00"))
            .calculationId(UUID.randomUUID())
            .publishedAt(Instant.parse("2026-11-23T09:00:00Z"))
            .build());

    assertThat(navReportRepository.findLatestSentNavRowBefore("TKF100", navDate)).isEmpty();
  }

  @Test
  void isHeldForReview_whileTheDatesOnlyCalculationIsUnsent() {
    var navDate = LocalDate.of(2026, 11, 23);
    navReportRepository.save(unitsRow(navDate, UUID.randomUUID(), "1.40660000", "16010000.00"));

    assertThat(navReportRepository.isHeldForReview("TKF100", navDate)).isTrue();
  }

  @Test
  void isHeldForReview_notOnceSebHasANavForTheDate_evenWithAnUnsentRevision() {
    var navDate = LocalDate.of(2026, 11, 23);
    var sent = UUID.randomUUID();
    navReportRepository.save(unitsRow(navDate, sent, "1.40000000", "16000000.00"));
    navReportRepository.markAsPublished(sent);
    navReportRepository.save(unitsRow(navDate, UUID.randomUUID(), "1.40660000", "16010000.00"));

    assertThat(navReportRepository.isHeldForReview("TKF100", navDate)).isFalse();
  }

  @Test
  void isHeldForReview_notForADateWithoutAnyCalculation() {
    var navDate = LocalDate.of(2026, 11, 23);
    navReportRepository.save(
        unitsRow(navDate.minusDays(1), UUID.randomUUID(), "1.40660000", "16010000.00"));

    assertThat(navReportRepository.isHeldForReview("TKF100", navDate)).isFalse();
  }

  private static NavReportRow securityRow(
      LocalDate navDate, UUID calculationId, String accountName, String marketValue) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode("TKF100")
        .accountType("SECURITY")
        .accountName(accountName)
        .accountId("IE00BFG1TM61")
        .quantity(new BigDecimal("100.00"))
        .marketPrice(new BigDecimal("10.00"))
        .marketValue(new BigDecimal(marketValue))
        .calculationId(calculationId)
        .build();
  }

  private static NavReportRow unitsRow(
      LocalDate navDate, UUID calculationId, String navPerUnit, String aum) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode("TKF100")
        .accountType("UNITS")
        .accountName("Total outstanding units:")
        .quantity(new BigDecimal("11374000.000"))
        .marketPrice(new BigDecimal(navPerUnit))
        .marketValue(new BigDecimal(aum))
        .calculationId(calculationId)
        .build();
  }

  private static NavReportRow componentRow(
      LocalDate navDate, UUID calculationId, String accountType, String marketValue) {
    return componentRow(navDate, calculationId, accountType, marketValue, null);
  }

  private static NavReportRow componentRow(
      LocalDate navDate,
      UUID calculationId,
      String accountType,
      String marketValue,
      Instant publishedAt) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode("TKF100")
        .accountType(accountType)
        .accountName(accountType)
        .quantity(new BigDecimal(marketValue))
        .marketPrice(new BigDecimal("1.00"))
        .marketValue(new BigDecimal(marketValue))
        .calculationId(calculationId)
        .publishedAt(publishedAt)
        .build();
  }

  private static NavReportRow navRow(
      LocalDate navDate, UUID calculationId, String navPerUnit, Instant publishedAt) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode("TKF100")
        .accountType("NAV")
        .accountName("Net Asset Value")
        .marketPrice(new BigDecimal(navPerUnit))
        .marketValue(new BigDecimal("1000000.00"))
        .calculationId(calculationId)
        .publishedAt(publishedAt)
        .build();
  }
}
