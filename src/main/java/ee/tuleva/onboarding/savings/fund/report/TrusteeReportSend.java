package ee.tuleva.onboarding.savings.fund.report;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

record TrusteeReportSend(LocalDate reportDate, Instant sentAt, int rowCount, BigDecimal nav) {}
