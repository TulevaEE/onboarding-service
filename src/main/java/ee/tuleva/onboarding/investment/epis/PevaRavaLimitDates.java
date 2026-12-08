package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.AFTER_NOTICE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.DEADLINE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.EXECUTION_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.NOTHING_DUE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.NOTICE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.RAVA_PAYMENT_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.SETTLED;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.WARNING_DAY;

import java.time.LocalDate;

public record PevaRavaLimitDates(
    LocalDate executionDate,
    LocalDate warningDay,
    LocalDate noticeDay,
    LocalDate deadline,
    LocalDate ravaPaymentDay,
    LocalDate reportsFreshFrom) {

  PevaRavaLimitDay dayOf(LocalDate day) {
    if (day.equals(ravaPaymentDay)) {
      return RAVA_PAYMENT_DAY;
    }
    if (day.isAfter(ravaPaymentDay)) {
      return SETTLED;
    }
    if (day.equals(executionDate)) {
      return EXECUTION_DAY;
    }
    if (day.equals(deadline)) {
      return DEADLINE_DAY;
    }
    if (day.equals(noticeDay)) {
      return NOTICE_DAY;
    }
    if (day.isAfter(noticeDay) && day.isBefore(executionDate)) {
      return AFTER_NOTICE_DAY;
    }
    if (day.equals(warningDay)) {
      return WARNING_DAY;
    }
    return NOTHING_DUE;
  }
}
