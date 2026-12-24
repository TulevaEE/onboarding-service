package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.CheckType.OWNERSHIP;
import static ee.tuleva.onboarding.investment.check.limit.OwnershipLimitCheckService.LEFT_OUT;
import static ee.tuleva.onboarding.investment.check.limit.StaleFundSizes.HOLDINGS;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RecordedOwnershipBasis {

  private static final String ISIN = "isin";
  private static final String UNDERLYING_FUND_SIZE = "underlyingFundSize";

  private final OwnershipLimitProvider ownershipLimitProvider;
  private final LimitCheckEventRepository limitCheckEventRepository;

  public Optional<OwnershipBasis> asOf(TulevaFund fund, LocalDate date) {
    return ownershipLimitProvider
        .findLatestByFundAsOf(fund, date)
        .map(limit -> basis(limit, latestOwnershipCheck(fund, date)));
  }

  private Optional<LimitCheckEvent> latestOwnershipCheck(TulevaFund fund, LocalDate date) {
    return limitCheckEventRepository
        .findFirstByFundAndCheckTypeAndCheckDateLessThanEqualOrderByCheckDateDesc(
            fund, OWNERSHIP, date);
  }

  private static OwnershipBasis basis(OwnershipLimit limit, Optional<LimitCheckEvent> check) {
    Map<String, Object> result = check.map(LimitCheckEvent::getResult).orElse(Map.of());
    return new OwnershipBasis(
        limit.softLimitPercent(),
        limit.hardLimitPercent(),
        check.map(LimitCheckEvent::getCheckDate).orElse(null),
        entries(result, HOLDINGS).stream()
            .filter(entry -> entry.get(ISIN) != null && entry.get(UNDERLYING_FUND_SIZE) != null)
            .collect(
                toMap(
                    entry -> String.valueOf(entry.get(ISIN)),
                    entry -> new BigDecimal(String.valueOf(entry.get(UNDERLYING_FUND_SIZE))),
                    (first, second) -> first)),
        entries(result, LEFT_OUT).stream()
            .map(entry -> entry.get(ISIN))
            .filter(Objects::nonNull)
            .map(String::valueOf)
            .collect(toSet()));
  }

  private static List<Map<?, ?>> entries(Map<String, Object> result, String key) {
    return result.get(key) instanceof List<?> list
        ? list.stream()
            .filter(Map.class::isInstance)
            .<Map<?, ?>>map(entry -> (Map<?, ?>) entry)
            .toList()
        : List.of();
  }
}
