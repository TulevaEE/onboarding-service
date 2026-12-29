package ee.tuleva.onboarding.auth.ocsp;

import static ee.tuleva.onboarding.auth.ocsp.AuthenticationException.Code.INVALID_INPUT;

import java.net.URI;
import java.security.cert.X509Certificate;
import java.security.cert.X509Extension;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.bouncycastle.asn1.ASN1InputStream;
import org.bouncycastle.asn1.ASN1OctetString;
import org.bouncycastle.asn1.ASN1Primitive;
import org.bouncycastle.asn1.DERIA5String;
import org.bouncycastle.asn1.x509.AccessDescription;
import org.bouncycastle.asn1.x509.AuthorityInformationAccess;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
public class OCSPUtils {
  private static final String AUTH_INFO_ACCESS = Extension.authorityInfoAccess.getId();

  public URI getResponderURI(X509Certificate certificate) {
    return getURIFromCertificate(certificate, AccessDescription.id_ad_ocsp);
  }

  private URI getURIFromCertificate(
      X509Certificate certificate, ASN1Primitive accessDescriptionToFind) {
    AuthorityInformationAccess authorityInformationAccess = null;
    try {
      ASN1Primitive extensionValue = getExtensionValue(certificate, AUTH_INFO_ACCESS);
      if (extensionValue != null) {
        authorityInformationAccess = AuthorityInformationAccess.getInstance(extensionValue);
      }
      List<String> urls =
          findUrlsFromAccessDescriptions(authorityInformationAccess, accessDescriptionToFind);
      return new URI(urls.getFirst());
    } catch (Exception e) {
      throw new AuthenticationException(INVALID_INPUT, "Unable to read certificate", e);
    }
  }

  private static @Nullable ASN1Primitive getExtensionValue(
      X509Extension x509Extension, String extensionId) throws Exception {
    byte[] extensionValueBytes = x509Extension.getExtensionValue(extensionId);
    if (extensionValueBytes == null) {
      return null;
    }

    ASN1InputStream extensionValueInputStream = new ASN1InputStream(extensionValueBytes);
    ASN1OctetString extensionValueOctetString =
        (ASN1OctetString) extensionValueInputStream.readObject();

    extensionValueInputStream = new ASN1InputStream(extensionValueOctetString.getOctets());
    return extensionValueInputStream.readObject();
  }

  private List<String> findUrlsFromAccessDescriptions(
      @Nullable AuthorityInformationAccess authInfoAccess, ASN1Primitive accessDescriptionToFind) {
    List<String> urls = new ArrayList<>();

    if (authInfoAccess != null) {
      List<AccessDescription> accessDescriptions =
          new ArrayList<>(Arrays.asList(authInfoAccess.getAccessDescriptions()));
      accessDescriptions.forEach(
          accessDescription -> {
            if (accessDescription.getAccessMethod().equals(accessDescriptionToFind)) {
              GeneralName name = accessDescription.getAccessLocation();
              if (name.getTagNo() == GeneralName.uniformResourceIdentifier) {
                String url = ((DERIA5String) name.getName()).getString();
                urls.add(url);
              }
            }
          });
    }

    return urls;
  }
}
