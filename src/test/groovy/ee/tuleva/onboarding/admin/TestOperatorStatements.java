package ee.tuleva.onboarding.admin;

import static java.nio.charset.StandardCharsets.US_ASCII;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import ee.tuleva.onboarding.admin.OperatorStatementProperties.MachineKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

final class TestOperatorStatements {

  static final String DASHBOARD_KEY_ID = "dashboard-test";
  static final Resource DASHBOARD_PUBLIC_KEY =
      new ClassPathResource("admin/test-dashboard-public-key.pem");
  static final ECKey DASHBOARD_KEY = dashboardKey();
  static final String OPERATOR = "operator@tuleva.ee";
  static final String OPERATOR_NAME = "Test Operator";
  static final String STATEMENT_ID = "statement-1";
  static final String AUDIENCE = "onboarding-service";
  static final String METHOD = "POST";
  static final String PATH = "/admin/transaction-batches/send";
  static final byte[] BODY = "{\"batches\":[{\"id\":7,\"version\":3}]}".getBytes(US_ASCII);
  static final String MACHINE_KEY_ID = "officialvaluestest";
  static final Resource MACHINE_PUBLIC_KEY =
      new ClassPathResource("admin/test-official-values-public-key.pem");
  static final ECKey MACHINE_KEY =
      keyPair(
          "admin/test-official-values-private-key.pem",
          "admin/test-official-values-public-key.pem");
  static final String MACHINE_PATH = "/admin/official-values/check";
  static final String MACHINE_ACTOR = "https://github.com/example/repository/actions/runs/1";

  private TestOperatorStatements() {}

  static OperatorStatementProperties pinningTheDashboardKey() {
    return new OperatorStatementProperties(
        Map.of(DASHBOARD_KEY_ID, DASHBOARD_PUBLIC_KEY), null, AUDIENCE, null);
  }

  static OperatorStatementProperties pinningTheDashboardAndMachineKeys() {
    return new OperatorStatementProperties(
        Map.of(DASHBOARD_KEY_ID, DASHBOARD_PUBLIC_KEY),
        Map.of(MACHINE_KEY_ID, new MachineKey(MACHINE_PUBLIC_KEY, MACHINE_PATH)),
        AUDIENCE,
        null);
  }

  static JWTClaimsSet.Builder machineClaims(Instant issuedAt, byte[] body) {
    return new JWTClaimsSet.Builder()
        .subject(MACHINE_ACTOR)
        .audience(AUDIENCE)
        .claim("method", METHOD)
        .claim("path", MACHINE_PATH)
        .claim("body_sha256", sha256(body))
        .issueTime(Date.from(issuedAt))
        .expirationTime(Date.from(issuedAt.plusSeconds(60)))
        .jwtID(STATEMENT_ID);
  }

  static String signedByTheMachine(JWTClaimsSet claims) {
    return signed(claims, header(MACHINE_KEY_ID), MACHINE_KEY);
  }

  static JWTClaimsSet.Builder claims(Instant issuedAt) {
    return new JWTClaimsSet.Builder()
        .subject(OPERATOR)
        .audience(AUDIENCE)
        .claim("name", OPERATOR_NAME)
        .claim("method", METHOD)
        .claim("path", PATH)
        .claim("body_sha256", sha256(BODY))
        .issueTime(Date.from(issuedAt))
        .expirationTime(Date.from(issuedAt.plusSeconds(60)))
        .jwtID(STATEMENT_ID);
  }

  static String signedByTheDashboard(JWTClaimsSet claims) {
    return signed(claims, header(DASHBOARD_KEY_ID), DASHBOARD_KEY);
  }

  static JWSHeader header(String keyId) {
    return new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keyId).build();
  }

  static String signed(JWTClaimsSet claims, JWSHeader header, ECKey key) {
    try {
      return signed(claims, header, new ECDSASigner(key));
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  static String signed(JWTClaimsSet claims, JWSHeader header, JWSSigner signer) {
    try {
      var jwt = new SignedJWT(header, claims);
      jwt.sign(signer);
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  static ECKey anotherP256Key() {
    try {
      return new ECKeyGenerator(Curve.P_256).generate();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  static String sha256(byte[] body) {
    try {
      return Base64URL.encode(MessageDigest.getInstance("SHA-256").digest(body)).toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static ECKey dashboardKey() {
    return keyPair("admin/test-dashboard-private-key.pem", "admin/test-dashboard-public-key.pem");
  }

  private static ECKey keyPair(String privateKeyPath, String publicKeyPath) {
    try {
      return JWK.parseFromPEMEncodedObjects(pem(privateKeyPath) + pem(publicKeyPath)).toECKey();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String pem(String path) {
    try (var in = new ClassPathResource(path).getInputStream()) {
      return new String(in.readAllBytes(), US_ASCII);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
