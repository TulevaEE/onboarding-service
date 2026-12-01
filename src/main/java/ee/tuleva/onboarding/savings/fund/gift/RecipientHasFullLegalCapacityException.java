package ee.tuleva.onboarding.savings.fund.gift;

import java.util.UUID;

class RecipientHasFullLegalCapacityException extends RuntimeException {

  RecipientHasFullLegalCapacityException(UUID giftLinkId) {
    super("Gift link recipient has full legal capacity: giftLinkId=" + giftLinkId);
  }
}
