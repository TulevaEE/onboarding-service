package ee.tuleva.onboarding.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

public record DailyUnitMovement(
    LocalDate date,
    BigDecimal issuedUnits,
    BigDecimal issuedAmount,
    BigDecimal redeemedUnits,
    BigDecimal redeemedAmount,
    BigDecimal unitsOutstanding) {}
