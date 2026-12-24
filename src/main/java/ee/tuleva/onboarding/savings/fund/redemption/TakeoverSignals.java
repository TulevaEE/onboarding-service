package ee.tuleva.onboarding.savings.fund.redemption;

import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

record TakeoverSignals(Set<TakeoverSignal> inSignalOrder) {

  static final TakeoverSignals NONE = new TakeoverSignals(Set.of());

  TakeoverSignals {
    Set<TakeoverSignal> ordered = EnumSet.noneOf(TakeoverSignal.class);
    ordered.addAll(inSignalOrder);
    inSignalOrder = Collections.unmodifiableSet(ordered);
  }

  @Nullable String holdComment() {
    return inSignalOrder.isEmpty() ? null : "takeoverSignals=" + inSignalOrder;
  }
}
