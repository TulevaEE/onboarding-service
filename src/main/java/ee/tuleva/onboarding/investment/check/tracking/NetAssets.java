package ee.tuleva.onboarding.investment.check.tracking;

import java.math.BigDecimal;

record NetAssets(BigDecimal openingSecurities, BigDecimal opening, BigDecimal closing) {}
