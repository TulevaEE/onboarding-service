package ee.tuleva.onboarding.investment.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TradePageLinkTest {

  @Test
  void aConfiguredTradePageIsLinkedOnTheMessagesLastLine() {
    assertThat(TradePageLink.below("Transaction batches finalized", "https://trade-page.invalid"))
        .isEqualTo("Transaction batches finalized\nTehingukorraldused: https://trade-page.invalid");
  }

  @Test
  void withoutATradePageTheMessageStaysAsItIs() {
    assertThat(TradePageLink.below("Transaction batches finalized", null))
        .isEqualTo("Transaction batches finalized");
  }

  @Test
  void aBlankTradePageAddressLinksNowhere() {
    assertThat(TradePageLink.below("Transaction batches finalized", "  "))
        .isEqualTo("Transaction batches finalized");
  }
}
