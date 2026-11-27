package org.noep.sa4.gateway.mock;

import org.noep.common.config.NoepProperties;
import org.noep.sa4.gateway.api.AadhaarOtpGateway;
import org.noep.sa4.gateway.mock.server.MockUidaiServer;
import org.noep.sa4.gateway.support.GatewayInvoker;
import org.springframework.stereotype.Component;

/** Adapter SA1 → (simulated) UIDAI. A real adapter would call the ASA endpoint with signed PID blocks. */
@Component
@ConditionalOnMockProviders
public class MockAadhaarOtpAdapter implements AadhaarOtpGateway {

    private static final String PROVIDER = "UIDAI";
    private final MockUidaiServer server;
    private final boolean devHints;

    public MockAadhaarOtpAdapter(MockUidaiServer server, NoepProperties props) {
        this.server = server;
        this.devHints = props.mock().exposeDevHints();
    }

    @Override
    public OtpInitiation initiateOtp(String identityNumber) {
        return GatewayInvoker.call(PROVIDER, 5000, () -> server.generateOtp(identityNumber, devHints));
    }

    @Override
    public OtpVerification verifyOtp(String transactionId, String otp) {
        return GatewayInvoker.call(PROVIDER, 5000, () -> server.verify(transactionId, otp));
    }
}
