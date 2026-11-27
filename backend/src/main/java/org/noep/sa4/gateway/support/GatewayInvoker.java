package org.noep.sa4.gateway.support;

import org.noep.sa4.gateway.api.GatewayException;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Calls an external provider with a client-side timeout, translating failures into
 * {@link GatewayException}. Used by every adapter (mock or real).
 */
public final class GatewayInvoker {

    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private GatewayInvoker() {}

    public static <T> T call(String provider, long timeoutMs, Callable<T> call) {
        Future<T> future = EXECUTOR.submit(call);
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new GatewayException(GatewayException.Type.TIMEOUT, provider,
                    provider + " did not respond within " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof GatewayException ge) {
                throw ge;
            }
            throw new GatewayException(GatewayException.Type.PROVIDER_ERROR, provider, provider + " call failed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(GatewayException.Type.PROVIDER_ERROR, provider, "Interrupted");
        }
    }
}
