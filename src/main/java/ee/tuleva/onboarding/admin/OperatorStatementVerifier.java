package ee.tuleva.onboarding.admin;

import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.BAD_SIGNATURE;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.BODY_MISMATCH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.EXPIRED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.ISSUED_IN_THE_FUTURE;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.KEY_NOT_FOR_THIS_PATH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.MALFORMED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.METHOD_MISMATCH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.NOT_A_TULEVA_ADDRESS;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.PATH_MISMATCH;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.REPLAYED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.TOO_LONG_LIVED;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.UNKNOWN_KEY;
import static ee.tuleva.onboarding.admin.OperatorStatementRefusal.WRONG_AUDIENCE;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.util.stream.Collectors.toUnmodifiableMap;
import static java.util.stream.Stream.concat;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import ee.tuleva.onboarding.admin.OperatorStatementProperties.MachineKey;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
class OperatorStatementVerifier {

  static final Duration STATEMENT_MAX_LIFETIME = Duration.ofSeconds(60);
  static final Duration CLOCK_SKEW = Duration.ofSeconds(10);
  private static final String TULEVA_DOMAIN = "tuleva.ee";

  private final Map<String, PinnedKey> pinnedKeysById;
  private final String audience;
  private final JdbcOperatorStatementUses uses;
  private final Clock clock;

  OperatorStatementVerifier(
      OperatorStatementProperties properties, JdbcOperatorStatementUses uses, Clock clock) {
    this.pinnedKeysById = pinnedKeys(properties);
    this.audience = properties.audience();
    this.uses = uses;
    this.clock = clock;
  }

  VerifiedStatement verify(String statement, String method, String path, byte[] body) {
    SignedJWT jwt = parse(statement);
    String keyId = keyIdOf(jwt);
    PinnedKey pinnedKey = requireSignedByAPinnedKey(jwt, keyId);
    JWTClaimsSet claims = claimsOf(jwt);
    requireMeantForThisService(claims);
    requireFresh(claims);
    requireTheSameRequest(claims, method, path, body);
    return switch (pinnedKey) {
      case OperatorKey _ -> statedOperator(claims);
      case MachineKeyForOnePath machineKey -> statedMachine(keyId, machineKey, path, claims);
    };
  }

  private StatedOperator statedOperator(JWTClaimsSet claims) {
    String email = tulevaAddressOf(claims);
    String name = nameOf(claims);
    String jti = required(claims.getJWTID());
    requireFirstUse(jti);
    return new StatedOperator(email, name, jti);
  }

  private StatedMachine statedMachine(
      String keyId, MachineKeyForOnePath machineKey, String path, JWTClaimsSet claims) {
    if (!machineKey.path().equals(path)) {
      throw new OperatorStatementRefusedException(KEY_NOT_FOR_THIS_PATH);
    }
    String actor = required(claims.getSubject()).strip();
    if (actor.isEmpty()) {
      throw new OperatorStatementRefusedException(MALFORMED);
    }
    String jti = required(claims.getJWTID());
    requireFirstUse(jti);
    return new StatedMachine(keyId, actor, jti);
  }

  private static SignedJWT parse(String statement) {
    try {
      return SignedJWT.parse(statement);
    } catch (ParseException e) {
      throw new OperatorStatementRefusedException(MALFORMED, e);
    }
  }

  private static String keyIdOf(SignedJWT jwt) {
    String keyId = jwt.getHeader().getKeyID();
    if (keyId == null) {
      throw new OperatorStatementRefusedException(UNKNOWN_KEY);
    }
    return keyId;
  }

  private PinnedKey requireSignedByAPinnedKey(SignedJWT jwt, String keyId) {
    PinnedKey pinnedKey = pinnedKeysById.get(keyId);
    if (pinnedKey == null) {
      throw new OperatorStatementRefusedException(UNKNOWN_KEY);
    }
    if (!JWSAlgorithm.ES256.equals(jwt.getHeader().getAlgorithm())
        || !verifies(jwt, pinnedKey.verifier())) {
      throw new OperatorStatementRefusedException(BAD_SIGNATURE);
    }
    return pinnedKey;
  }

  private static boolean verifies(SignedJWT jwt, JWSVerifier pinnedKey) {
    try {
      return jwt.verify(pinnedKey);
    } catch (JOSEException e) {
      return false;
    }
  }

  private static JWTClaimsSet claimsOf(SignedJWT jwt) {
    try {
      return jwt.getJWTClaimsSet();
    } catch (ParseException e) {
      throw new OperatorStatementRefusedException(MALFORMED, e);
    }
  }

  private void requireMeantForThisService(JWTClaimsSet claims) {
    if (!List.of(audience).equals(claims.getAudience())) {
      throw new OperatorStatementRefusedException(WRONG_AUDIENCE);
    }
  }

  private void requireFresh(JWTClaimsSet claims) {
    Instant now = clock.instant();
    Instant issuedAt = requiredInstant(claims.getIssueTime());
    Instant expiresAt = requiredInstant(claims.getExpirationTime());
    if (!expiresAt.isAfter(issuedAt)) {
      throw new OperatorStatementRefusedException(MALFORMED);
    }
    if (issuedAt.isAfter(now.plus(CLOCK_SKEW))) {
      throw new OperatorStatementRefusedException(ISSUED_IN_THE_FUTURE);
    }
    if (Duration.between(issuedAt, expiresAt).compareTo(STATEMENT_MAX_LIFETIME) > 0) {
      throw new OperatorStatementRefusedException(TOO_LONG_LIVED);
    }
    if (!now.isBefore(expiresAt.plus(CLOCK_SKEW))) {
      throw new OperatorStatementRefusedException(EXPIRED);
    }
  }

  private static void requireTheSameRequest(
      JWTClaimsSet claims, String method, String path, byte[] body) {
    if (!method.equals(stringClaim(claims, "method"))) {
      throw new OperatorStatementRefusedException(METHOD_MISMATCH);
    }
    if (!path.equals(stringClaim(claims, "path"))) {
      throw new OperatorStatementRefusedException(PATH_MISMATCH);
    }
    if (!sha256(body).equals(stringClaim(claims, "body_sha256"))) {
      throw new OperatorStatementRefusedException(BODY_MISMATCH);
    }
  }

  private static String tulevaAddressOf(JWTClaimsSet claims) {
    String address = required(claims.getSubject()).toLowerCase(Locale.ROOT);
    int at = address.indexOf('@');
    if (at < 1 || !address.substring(at + 1).equals(TULEVA_DOMAIN)) {
      throw new OperatorStatementRefusedException(NOT_A_TULEVA_ADDRESS);
    }
    return address;
  }

  private static String nameOf(JWTClaimsSet claims) {
    String name = stringClaim(claims, "name").strip();
    if (name.isEmpty()) {
      throw new OperatorStatementRefusedException(MALFORMED);
    }
    return name;
  }

  private void requireFirstUse(String jti) {
    if (!uses.firstUse(jti)) {
      throw new OperatorStatementRefusedException(REPLAYED);
    }
  }

  private static String stringClaim(JWTClaimsSet claims, String name) {
    try {
      return required(claims.getStringClaim(name));
    } catch (ParseException e) {
      throw new OperatorStatementRefusedException(MALFORMED, e);
    }
  }

  private static Instant requiredInstant(@Nullable Date claim) {
    return required(claim == null ? null : claim.toInstant());
  }

  private static <T> T required(@Nullable T claim) {
    if (claim == null) {
      throw new OperatorStatementRefusedException(MALFORMED);
    }
    return claim;
  }

  private static String sha256(byte[] body) {
    try {
      return Base64URL.encode(MessageDigest.getInstance("SHA-256").digest(body)).toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is unavailable", e);
    }
  }

  private static Map<String, PinnedKey> pinnedKeys(OperatorStatementProperties properties) {
    Map<String, PinnedKey> operatorKeys =
        properties.publicKeys().entrySet().stream()
            .collect(
                toUnmodifiableMap(
                    Map.Entry::getKey,
                    entry -> new OperatorKey(verifierOf(entry.getKey(), entry.getValue()))));
    Map<String, PinnedKey> machineKeys =
        properties.machineKeys().entrySet().stream()
            .collect(
                toUnmodifiableMap(
                    Map.Entry::getKey, entry -> machineKey(entry.getKey(), entry.getValue())));
    return concat(operatorKeys.entrySet().stream(), machineKeys.entrySet().stream())
        .collect(
            toUnmodifiableMap(
                Map.Entry::getKey,
                Map.Entry::getValue,
                (operatorKey, machineKey) -> {
                  throw new IllegalStateException(
                      "Statement key pinned both for operators and for a machine");
                }));
  }

  private static PinnedKey machineKey(String keyId, MachineKey key) {
    return new MachineKeyForOnePath(verifierOf(keyId, key.publicKey()), key.path());
  }

  private sealed interface PinnedKey permits OperatorKey, MachineKeyForOnePath {
    JWSVerifier verifier();
  }

  private record OperatorKey(JWSVerifier verifier) implements PinnedKey {}

  private record MachineKeyForOnePath(JWSVerifier verifier, String path) implements PinnedKey {}

  private static JWSVerifier verifierOf(String keyId, Resource pem) {
    try (var in = pem.getInputStream()) {
      if (JWK.parseFromPEMEncodedObjects(new String(in.readAllBytes(), US_ASCII))
              instanceof ECKey key
          && Curve.P_256.equals(key.getCurve())) {
        return new ECDSAVerifier(key.toECPublicKey());
      }
    } catch (IOException | JOSEException e) {
      throw new IllegalStateException("Unreadable operator statement key: keyId=" + keyId, e);
    }
    throw new IllegalStateException(
        "Operator statement key must be an EC P-256 public key: keyId=" + keyId);
  }
}
