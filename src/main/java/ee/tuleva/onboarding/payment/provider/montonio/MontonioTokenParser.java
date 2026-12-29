package ee.tuleva.onboarding.payment.provider.montonio;

import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.crypto.MACVerifier;
import java.text.ParseException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class MontonioTokenParser {

  private final JsonMapper objectMapper;
  private final MontonioPaymentChannelConfiguration montonioPaymentChannelConfiguration;

  public JWSObject parseSerialized(@Nullable String serializedToken) {
    if (serializedToken == null || serializedToken.isBlank()) {
      throw new BadCredentialsException("Missing payment token");
    }
    try {
      return JWSObject.parse(serializedToken);
    } catch (ParseException e) {
      throw new BadCredentialsException("Malformed payment token", e);
    }
  }

  @SneakyThrows
  public MontonioOrderToken parse(JWSObject token) {
    return objectMapper.readValue(token.getPayload().toString(), MontonioOrderToken.class);
  }

  public void verifyToken(JWSObject token) {
    String secretKey =
        Optional.ofNullable(montonioPaymentChannelConfiguration.getSecretKey(accessKey(token)))
            .orElseThrow(() -> new BadCredentialsException("Unknown payment channel"));
    verifyToken(token, secretKey);
  }

  @SneakyThrows
  public void verifyToken(JWSObject token, String secretKey) {
    var verifier = new MACVerifier(secretKey.getBytes());
    if (!verifier.supportedJWSAlgorithms().contains(token.getHeader().getAlgorithm())) {
      throw new BadCredentialsException("Unsupported payment token algorithm");
    }
    if (!token.verify(verifier)) {
      throw new BadCredentialsException("Token not verified");
    }
  }

  private static String accessKey(JWSObject token) {
    return Optional.ofNullable(token.getPayload().toJSONObject())
        .map(payload -> payload.get("accessKey"))
        .map(Object::toString)
        .orElseThrow(() -> new BadCredentialsException("Missing accessKey in token"));
  }
}
