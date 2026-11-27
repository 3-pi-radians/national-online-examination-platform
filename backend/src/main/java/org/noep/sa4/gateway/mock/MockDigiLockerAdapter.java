package org.noep.sa4.gateway.mock;

import org.noep.common.config.NoepProperties;
import org.noep.common.util.Hashing;
import org.noep.sa4.gateway.api.DigiLockerGateway;
import org.noep.sa4.gateway.mock.server.MockDigiLockerServer;
import org.noep.sa4.gateway.mock.server.SyntheticIdentityRegistry.Persona;
import org.noep.sa4.gateway.support.GatewayInvoker;
import org.springframework.stereotype.Component;

import java.util.List;

/** Adapter SA1 → (simulated) DigiLocker, enforcing the client-side timeout. */
@Component
@ConditionalOnMockProviders
public class MockDigiLockerAdapter implements DigiLockerGateway {

    private static final String PROVIDER = "DIGILOCKER";
    private final MockDigiLockerServer server;
    private final long timeoutMs;

    public MockDigiLockerAdapter(MockDigiLockerServer server, NoepProperties props) {
        this.server = server;
        this.timeoutMs = props.mock().digilocker().clientTimeoutMs();
    }

    @Override
    public AuthorizationRequest startAuthorization(Scope scope, String loginHint, String state) {
        var request = GatewayInvoker.call(PROVIDER, timeoutMs, () -> server.createRequest(scope, loginHint, state));
        return new AuthorizationRequest(request.requestId(), "/digilocker/consent/" + request.requestId());
    }

    @Override
    public AccessToken exchangeCode(String code, String state) {
        var token = GatewayInvoker.call(PROVIDER, timeoutMs, () -> server.exchange(code, state));
        return new AccessToken(token.token(), token.digiLockerId());
    }

    @Override
    public VerifiedProfile fetchProfile(String accessToken) {
        Persona p = GatewayInvoker.call(PROVIDER, timeoutMs, () -> server.resource(accessToken));
        return new VerifiedProfile(p.digiLockerId(), p.name(), p.dateOfBirth(), p.gender(), p.maskedIdentityRef());
    }

    @Override
    public List<IssuedDocument> fetchIssuedDocuments(String accessToken) {
        Persona p = GatewayInvoker.call(PROVIDER, timeoutMs, () -> server.resource(accessToken));
        return p.documents().stream().map(d -> new IssuedDocument(
                d.docType(),
                "in.gov.digilocker." + d.docType().toLowerCase() + "-" + Hashing.sha256Hex(p.digiLockerId() + d.docType()).substring(0, 12),
                d.issuer(), p.name(), d.qualification(), d.passingYear(), d.percentage(), d.issueDate(), d.verified()))
                .toList();
    }
}
