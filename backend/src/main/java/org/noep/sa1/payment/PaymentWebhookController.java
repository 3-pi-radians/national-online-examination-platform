package org.noep.sa1.payment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa1.payment.PaymentViews.WebhookResult;
import org.springframework.web.bind.annotation.*;

/**
 * Server-to-server callback from the payment provider (through the SA4 gateway contract).
 * The raw body is verified with the provider's HMAC signature before anything is trusted.
 */
@Tag(name = "Integration callbacks")
@RestController
@RequiredArgsConstructor
public class PaymentWebhookController {

    private final PaymentService service;

    @Operation(summary = "Payment provider webhook (signed)")
    @PostMapping(value = "/api/integrations/payments/webhook", consumes = "application/json")
    public WebhookResult webhook(@RequestBody String rawBody,
                                 @RequestHeader(value = "X-MockPay-Signature", required = false) String signature) {
        return service.handleWebhook(rawBody, signature);
    }
}
