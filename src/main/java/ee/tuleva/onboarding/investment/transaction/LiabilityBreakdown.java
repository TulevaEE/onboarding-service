package ee.tuleva.onboarding.investment.transaction;

import java.math.BigDecimal;

public record LiabilityBreakdown(
    BigDecimal managementFee,
    BigDecimal depotFee,
    BigDecimal pevaRava,
    BigDecimal r16,
    BigDecimal r45Net,
    BigDecimal pendingBuys,
    BigDecimal pendingSells,
    BigDecimal unsettledTradePayables,
    BigDecimal unsettledTradeReceivables,
    BigDecimal unreconciledBankReceipts,
    BigDecimal fundUnitsReservedValue,
    BigDecimal incomingPaymentsClearing,
    BigDecimal unitReceivable,
    BigDecimal unitReceivableReported,
    BigDecimal unitReceivableReceived,
    BigDecimal reservedPayouts) {}
