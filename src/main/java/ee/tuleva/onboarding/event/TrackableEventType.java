package ee.tuleva.onboarding.event;

import org.jspecify.annotations.NullMarked;

// Each value must declare whether it is publishable by a client via POST /v1/t.
// Server-emitted events (auth, ledger, audit of represented-party actions) must be
// clientPublishable=false so authenticated callers can't forge event_log rows that
// claim a privileged server-side action happened. When adding a new value, decide
// deliberately: client-tracked instrumentation (page views, clicks) is true;
// anything published from a @Service / @Component is false.
@NullMarked
public enum TrackableEventType {
  LOGIN(false),
  GET_ACCOUNT_STATEMENT(false),
  GET_CASH_FLOWS(false),
  MANDATE_SUCCESSFUL(false),
  MANDATE_DENIED(false),
  PAGE_VIEW(true),
  PAYMENT_LINK(false),
  CLICK(true),
  NUDGE_VIEW(true),
  NUDGE_CLICK(true),
  // Where the person came from (UTM tags, ad click ids, referrer host, landing page), first and
  // last touch, sent once per visit after login. Values are campaign labels, not personal data.
  ATTRIBUTION(true),
  // How a successful login went: the methods tried and why earlier attempts failed.
  LOGIN_ATTEMPTS(true),
  CAPITAL_TRANSFER_STATE_CHANGE(false),
  SAVINGS_FUND_ONBOARDING_STATUS_CHANGE(false),
  SUBSCRIPTION_BATCH_CREATED(false),
  ROLE_SWITCH(false),
  MINOR_SELF_LOGIN(false),
  MINOR_CUSTODY_VERIFICATION(false),
  MINOR_DEPOSIT_VERIFIED(false),
  MINOR_REDEMPTION(false),
  RECURRING_PAYMENT_CONFIRMED(false),
  APP_CONNECTED(false),
  CONTACT_DETAILS_CHANGE(false),
  SAVINGS_FUND_REDEMPTION_REQUESTED(false);

  private final boolean clientPublishable;

  TrackableEventType(boolean clientPublishable) {
    this.clientPublishable = clientPublishable;
  }

  public boolean isClientPublishable() {
    return clientPublishable;
  }
}
