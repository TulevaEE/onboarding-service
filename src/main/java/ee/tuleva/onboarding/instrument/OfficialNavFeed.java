package ee.tuleva.onboarding.instrument;

import org.jspecify.annotations.Nullable;

public record OfficialNavFeed(
    String isin, OfficialNavSource source, @Nullable String sourceId, String currency) {

  public String requireSourceId() {
    if (sourceId == null) {
      throw new IllegalStateException(
          "Official NAV source id missing: isin=" + isin + ", source=" + source);
    }
    return sourceId;
  }

  public void requireSource(OfficialNavSource expectedSource) {
    if (source != expectedSource) {
      throw new IllegalStateException(
          "Official NAV feed sent to another source: isin="
              + isin
              + ", source="
              + source
              + ", askedOf="
              + expectedSource);
    }
  }

  public void requirePublishedIn(String publishedCurrency) {
    if (!currency.equals(publishedCurrency)) {
      throw new IllegalStateException(
          "Official NAV published in another currency than configured: isin="
              + isin
              + ", source="
              + source
              + ", published="
              + publishedCurrency
              + ", configured="
              + currency);
    }
  }
}
