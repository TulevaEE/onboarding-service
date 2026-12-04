package ee.tuleva.onboarding.investment.transaction;

import org.jspecify.annotations.NullMarked;

@NullMarked
record RecordedSend(long id, OrderSend send) {}
