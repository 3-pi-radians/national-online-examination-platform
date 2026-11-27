package org.noep.sa1.payment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.payment.PaymentViews.OrderView;
import org.noep.sa1.payment.PaymentViews.Receipt;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Payments (candidate)")
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService service;

    @GetMapping("/{orderRef}")
    public OrderView get(@PathVariable String orderRef) {
        return service.getOrder(CurrentPrincipal.candidateId(), orderRef);
    }

    @Operation(summary = "Status enquiry with the payment provider (recovers missing/late webhooks)")
    @PostMapping("/{orderRef}/refresh")
    public OrderView refresh(@PathVariable String orderRef) {
        return service.refreshStatus(CurrentPrincipal.candidateId(), orderRef);
    }

    @PostMapping("/{orderRef}/cancel")
    public OrderView cancel(@PathVariable String orderRef) {
        return service.cancel(CurrentPrincipal.candidateId(), orderRef);
    }

    @GetMapping("/{orderRef}/receipt")
    public Receipt receipt(@PathVariable String orderRef) {
        return service.receipt(CurrentPrincipal.candidateId(), orderRef);
    }
}
