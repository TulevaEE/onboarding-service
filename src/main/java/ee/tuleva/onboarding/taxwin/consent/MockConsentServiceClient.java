package ee.tuleva.onboarding.taxwin.consent;

import static java.nio.charset.StandardCharsets.US_ASCII;

import ee.tuleva.onboarding.taxwin.ConsentAlreadyApproved;
import ee.tuleva.onboarding.taxwin.ConsentDocument;
import ee.tuleva.onboarding.taxwin.ConsentRequest;
import ee.tuleva.onboarding.taxwin.ConsentServiceClient;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("mock")
class MockConsentServiceClient implements ConsentServiceClient {

  private static final String EMPTY_PAGE_PDF =
      """
      %PDF-1.4
      1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
      2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
      3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] >> endobj
      trailer << /Root 1 0 R >>
      %%EOF
      """;

  private final Set<String> approvedPersonalCodes = ConcurrentHashMap.newKeySet();

  @Override
  public ConsentRequest requestConsent(String personalCode, Locale locale) {
    return approvedPersonalCodes.contains(personalCode)
        ? new ConsentAlreadyApproved()
        : new ConsentDocument(personalCode, EMPTY_PAGE_PDF.getBytes(US_ASCII));
  }

  @Override
  public void approve(String confirmReference, byte[] signedContainer) {
    approvedPersonalCodes.add(confirmReference);
  }

  @Override
  public Optional<String> findReference(String personalCode) {
    return Optional.of("mock-consent-reference")
        .filter(reference -> approvedPersonalCodes.contains(personalCode));
  }
}
