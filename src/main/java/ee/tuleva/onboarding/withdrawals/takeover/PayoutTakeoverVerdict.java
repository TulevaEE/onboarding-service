package ee.tuleva.onboarding.withdrawals.takeover;

import java.util.Set;

enum PayoutTakeoverVerdict {
  WOULD_HOLD,
  WOULD_SEND,
  INCOMPLETE;

  static PayoutTakeoverVerdict of(
      Set<TakeoverSignal> fired, Set<TakeoverSignal> unanswered, int signalsThatHold) {
    if (fired.size() >= signalsThatHold) {
      return WOULD_HOLD;
    }
    return fired.size() + unanswered.size() >= signalsThatHold ? INCOMPLETE : WOULD_SEND;
  }
}
