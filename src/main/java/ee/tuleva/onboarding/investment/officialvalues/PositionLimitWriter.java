package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Written;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PositionLimitWriter {

  private final PositionLimitRepository positionLimits;
  private final InstrumentReferenceRepository instruments;

  Written write(StoredCheck check) {
    return DocumentRows.read(check.documentRows(), DocumentLimit::of).values().stream()
        .map(limit -> write(limit, check.id()))
        .reduce(Written.NOTHING, Written::plus);
  }

  private Written write(DocumentLimit limit, long checkId) {
    List<PositionLimit> onTheDate =
        positionLimits.findByFundAndEffectiveDate(limit.fund(), limit.effectiveDate());
    return onTheDate.stream()
        .filter(stored -> stored.getIsin().equals(limit.isin()))
        .findFirst()
        .map(stored -> link(stored, checkId))
        .orElseGet(() -> insert(limit, checkId));
  }

  private Written link(PositionLimit stored, long checkId) {
    if (stored.getOfficialValuesCheckId() == null) {
      stored.setOfficialValuesCheckId(checkId);
      positionLimits.save(stored);
    }
    return new Written(0, 1);
  }

  private Written insert(DocumentLimit limit, long checkId) {
    positionLimits.save(
        PositionLimit.builder()
            .fund(limit.fund())
            .isin(limit.isin())
            .effectiveDate(limit.effectiveDate())
            .label(displayNameOf(limit.isin()))
            .softLimitPercent(limit.soft())
            .hardLimitPercent(limit.hard())
            .officialValuesCheckId(checkId)
            .build());
    return new Written(1, 0);
  }

  private String displayNameOf(String isin) {
    return instruments
        .findByIsin(isin)
        .map(InstrumentReference::getDisplayName)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Position limit for an unknown instrument: isin=" + isin));
  }
}
