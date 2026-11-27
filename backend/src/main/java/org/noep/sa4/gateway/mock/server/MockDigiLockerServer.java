package org.noep.sa4.gateway.mock.server;

import lombok.extern.slf4j.Slf4j;
import org.noep.common.config.NoepProperties;
import org.noep.common.util.Refs;
import org.noep.sa4.gateway.api.DigiLockerGateway.Scope;
import org.noep.sa4.gateway.api.GatewayException;
import org.noep.sa4.gateway.mock.ConditionalOnMockProviders;
import org.noep.sa4.gateway.mock.server.SyntheticIdentityRegistry.Persona;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulated DigiLocker: consent requests, the consent decision taken on the (mock) DigiLocker screen,
 * authorisation codes, access tokens, profile and issued documents. The consent screen can ask the
 * mock to misbehave afterwards (provider error or timeout) to exercise failure handling.
 */
@Slf4j
@Component
@ConditionalOnMockProviders
public class MockDigiLockerServer {

    public enum Simulation { NONE, PROVIDER_ERROR, TIMEOUT }

    public record ConsentRequest(String requestId, Scope scope, Persona persona, String state, Instant createdAt,
                                 boolean decided) {}

    public record Decision(String state, String code, String error) {}

    public record IssuedToken(String token, String digiLockerId) {}

    private record Grant(String requestId, Persona persona, String state, Simulation simulation, Instant expiresAt) {}

    private record Token(Persona persona, Simulation simulation, Instant expiresAt) {}

    private final SyntheticIdentityRegistry registry;
    private final NoepProperties.Mock.DigiLocker config;
    private final Map<String, ConsentRequest> requests = new ConcurrentHashMap<>();
    private final Map<String, Grant> codes = new ConcurrentHashMap<>();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    public MockDigiLockerServer(SyntheticIdentityRegistry registry, NoepProperties props) {
        this.registry = registry;
        this.config = props.mock().digilocker();
    }

    public ConsentRequest createRequest(Scope scope, String loginHint, String state) {
        Persona persona = registry.byLoginHint(loginHint).orElseThrow(() ->
                new GatewayException(GatewayException.Type.NOT_FOUND, "DIGILOCKER", "No DigiLocker account linked"));
        ConsentRequest r = new ConsentRequest("DLREQ-" + Refs.token().substring(0, 16), scope, persona, state, Instant.now(), false);
        requests.put(r.requestId(), r);
        return r;
    }

    public ConsentRequest getRequest(String requestId) {
        ConsentRequest r = requests.get(requestId);
        if (r == null) {
            throw new GatewayException(GatewayException.Type.NOT_FOUND, "DIGILOCKER", "Unknown consent request");
        }
        return r;
    }

    /** The candidate's choice on the DigiLocker consent screen. */
    public Decision decide(String requestId, boolean allow, Simulation simulation) {
        ConsentRequest r = getRequest(requestId);
        if (r.decided()) {
            throw new GatewayException(GatewayException.Type.CONFLICT, "DIGILOCKER", "Consent already given");
        }
        requests.put(requestId, new ConsentRequest(r.requestId(), r.scope(), r.persona(), r.state(), r.createdAt(), true));
        if (!allow) {
            return new Decision(r.state(), null, "access_denied");
        }
        String code = "DLCODE-" + Refs.token().substring(0, 20);
        codes.put(code, new Grant(requestId, r.persona(), r.state(), simulation == null ? Simulation.NONE : simulation,
                Instant.now().plusSeconds(120)));
        return new Decision(r.state(), code, null);
    }

    public IssuedToken exchange(String code, String state) {
        Grant g = codes.remove(code == null ? "" : code);
        if (g == null || Instant.now().isAfter(g.expiresAt())) {
            throw new GatewayException(GatewayException.Type.INVALID_REQUEST, "DIGILOCKER", "invalid_grant");
        }
        if (!g.state().equals(state)) {
            throw new GatewayException(GatewayException.Type.INVALID_REQUEST, "DIGILOCKER", "state mismatch");
        }
        simulate(g.simulation());
        String token = "DLTOKEN-" + Refs.token();
        Token t = new Token(g.persona(), g.simulation(), Instant.now().plusSeconds(600));
        tokens.put(token, t);
        return new IssuedToken(token, g.persona().digiLockerId());
    }

    public Persona resource(String accessToken) {
        Token t = tokens.get(accessToken == null ? "" : accessToken);
        if (t == null || Instant.now().isAfter(t.expiresAt())) {
            throw new GatewayException(GatewayException.Type.ACCESS_DENIED, "DIGILOCKER", "invalid_token");
        }
        return t.persona();
    }

    private void simulate(Simulation simulation) {
        if (simulation == Simulation.PROVIDER_ERROR) {
            throw new GatewayException(GatewayException.Type.PROVIDER_ERROR, "DIGILOCKER",
                    "DigiLocker returned HTTP 503");
        }
        if (simulation == Simulation.TIMEOUT) {
            try {
                Thread.sleep(config.simulatedTimeoutMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
