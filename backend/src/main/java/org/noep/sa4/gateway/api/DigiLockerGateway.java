package org.noep.sa4.gateway.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DigiLocker (OAuth 2.0 consent, verified profile, issued documents). */
public interface DigiLockerGateway {

    enum Scope { PROFILE, DOCUMENTS }

    /**
     * Starts the consent flow. {@code authorizationUrl} is where the candidate is sent to sign in to
     * DigiLocker and allow or deny access; DigiLocker then returns to the platform with code/state.
     */
    AuthorizationRequest startAuthorization(Scope scope, String loginHint, String state);

    /** Exchanges the authorisation code for an access token. Throws ACCESS_DENIED, TIMEOUT, PROVIDER_ERROR. */
    AccessToken exchangeCode(String code, String state);

    VerifiedProfile fetchProfile(String accessToken);

    List<IssuedDocument> fetchIssuedDocuments(String accessToken);

    record AuthorizationRequest(String requestId, String authorizationUrl) {}

    record AccessToken(String token, String digiLockerId) {}

    record VerifiedProfile(String digiLockerId, String name, LocalDate dateOfBirth, String gender,
                           String maskedIdentityRef) {}

    record IssuedDocument(String docType, String documentRef, String issuer, String nameOnDocument,
                          String qualification, Integer passingYear, BigDecimal percentage, LocalDate issueDate,
                          boolean verified) {}
}
