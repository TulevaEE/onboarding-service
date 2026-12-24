package ee.tuleva.onboarding.investment.officialvalues;

import ee.tuleva.onboarding.admin.StatedMachine;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class OfficialValuesCheckService {

  private final OfficialValuesChecker checker;
  private final OfficialValuesCheckRepository checks;
  private final OfficialValuesCheckNotifier notifier;
  private final Clock clock;

  OfficialValuesCheckResponse check(OfficialValuesCheckRequest request, StatedMachine machine) {
    var check =
        checks
            .save(OfficialValuesCheck.of(request, checker.check(request), machine, clock.instant()))
            .stored();
    notifier.posted(check);
    return OfficialValuesCheckResponse.of(check);
  }
}
