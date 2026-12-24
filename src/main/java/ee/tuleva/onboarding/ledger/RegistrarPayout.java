package ee.tuleva.onboarding.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record RegistrarPayout(
    LocalDate bookingDate, BigDecimal amount, @Nullable String remittance) {}
