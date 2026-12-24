package ee.tuleva.onboarding.auth.mobileid;

import static ee.tuleva.onboarding.error.response.ErrorsResponse.ofSingleError;

import ee.sk.mid.*;
import ee.sk.mid.exception.*;
import ee.sk.mid.rest.MidConnector;
import ee.sk.mid.rest.MidSessionStatusPoller;
import ee.sk.mid.rest.dao.MidSessionStatus;
import ee.sk.mid.rest.dao.request.MidAuthenticationRequest;
import ee.sk.mid.rest.dao.response.MidAuthenticationResponse;
import ee.tuleva.onboarding.auth.ocsp.CertificateRevocationCheck;
import ee.tuleva.onboarding.auth.ocsp.CertificateRevokedException;
import ee.tuleva.onboarding.auth.ocsp.CertificateStatusUnavailableException;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@AllArgsConstructor
public class MobileIdAuthService {
  private final MidClient client;
  private final MidAuthenticationResponseValidator validator;
  private final MidConnector connector;
  private final MidSessionStatusPoller poller;
  private final MobileNumberNormalizer normalizer;
  private final CertificateRevocationCheck mobileIdCertificateRevocationCheck;

  public MobileIDSession startLogin(String phoneNumber, String personalCode) {

    String canonicalPhoneNumber = normalizer.normalize(phoneNumber);
    MidAuthenticationHashToSign authenticationHash =
        MidAuthenticationHashToSign.generateRandomHashOfDefaultType();

    String verificationCode = authenticationHash.calculateVerificationCode();

    MidAuthenticationRequest request =
        getBuildMidAuthenticationRequest(canonicalPhoneNumber, personalCode, authenticationHash);
    MidAuthenticationResponse response = authenticate(request);

    return new MobileIDSession(
        response.getSessionID(), verificationCode, authenticationHash, request.getPhoneNumber());
  }

  private MidAuthenticationResponse authenticate(MidAuthenticationRequest request) {
    try {
      return connector.authenticate(request);
    } catch (MidNotMidClientException e) {
      throw new MobileIdNotMidClientException();
    }
  }

  public boolean isLoginComplete(MobileIDSession session) {
    MidAuthenticationResult authenticationResult;

    try {
      MidSessionStatus sessionStatus =
          poller.fetchFinalAuthenticationSessionStatus(session.getSessionId());

      if (sessionStatus == null || "RUNNING".equalsIgnoreCase(sessionStatus.getState())) {
        return false;
      }

      if ("COMPLETE".equalsIgnoreCase(sessionStatus.getState())) {
        MidAuthentication authentication =
            client.createMobileIdAuthentication(sessionStatus, session.getAuthenticationHash());

        authenticationResult = validator.validate(authentication);

        if (!authenticationResult.isValid()) {
          throw MobileIdException.ofErrors(authenticationResult.getErrors());
        }

        requireCertificateNotRevoked(authentication);

        MidAuthenticationIdentity authenticationIdentity =
            authenticationResult.getAuthenticationIdentity();

        session.updateSessionInfo(
            authenticationIdentity.getGivenName(),
            authenticationIdentity.getSurName(),
            authenticationIdentity.getIdentityCode());

        return authenticationResult.isValid();
      }

    } catch (MidUserCancellationException e) {
      throw new MobileIdException(
          ofSingleError("mobile.id.cancelled", "You cancelled operation from your phone."));
    } catch (MidNotMidClientException e) {
      throw new MobileIdNotMidClientException();
    } catch (MidSessionTimeoutException e) {
      throw new MobileIdException(
          ofSingleError(
              "mobile.id.timeout",
              "You didn't type in PIN code into your phone or there was a communication error."));
    } catch (MidPhoneNotAvailableException e) {
      throw new MobileIdException(
          ofSingleError(
              "mobile.id.no.signal",
              "Unable to reach your phone. Please make sure your phone has mobile coverage."));
    } catch (MidDeliveryException e) {
      throw new MobileIdException(
          ofSingleError(
              "mobile.id.communication.error", "Communication error. Unable to reach your phone."));
    } catch (MidInvalidUserConfigurationException e) {
      throw new MobileIdException(
          ofSingleError(
              "mobile.id.configuration.error",
              "Mobile-ID configuration on your SIM card differs from what is configured on service provider's side. Please contact your mobile operator."));
    } catch (MidSessionNotFoundException
        | MidMissingOrInvalidParameterException
        | MidUnauthorizedException e) {
      log.error(
          "Integrator-side error with MID integration (including insufficient input validation) or configuration",
          e);
      throw new MobileIdException(
          ofSingleError("mobile.id.error", "Client side error with mobile-ID integration."));
    } catch (MidInternalErrorException e) {
      log.warn("MID service returned internal error that cannot be handled locally.", e);
      throw new MobileIdException(ofSingleError("mobile.id.internal.error", "MID internal error"));
    }

    return false;
  }

  private void requireCertificateNotRevoked(MidAuthentication authentication) {
    try {
      mobileIdCertificateRevocationCheck.requireNotRevoked(authentication.getCertificate());
    } catch (CertificateRevokedException e) {
      throw new MobileIdException(
          ofSingleError(
              "mobile.id.certificates.revoked", "Your Mobile-ID certificate is revoked."));
    } catch (CertificateStatusUnavailableException e) {
      log.error("Mobile-ID certificate status unavailable", e);
      throw new MobileIdException(ofSingleError("mobile.id.internal.error", "MID internal error"));
    }
  }

  private MidAuthenticationRequest getBuildMidAuthenticationRequest(
      String phoneNumber, String personalCode, MidAuthenticationHashToSign authenticationHash) {
    return MidAuthenticationRequest.newBuilder()
        .withPhoneNumber(phoneNumber)
        .withNationalIdentityNumber(personalCode)
        .withHashToSign(authenticationHash)
        .withLanguage(MidLanguage.ENG)
        .withDisplayText("Log into self-service")
        .withDisplayTextFormat(MidDisplayTextFormat.GSM7)
        .build();
  }
}
