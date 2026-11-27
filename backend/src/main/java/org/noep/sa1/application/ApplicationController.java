package org.noep.sa1.application;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.application.ApplicationViews.*;
import org.noep.sa1.payment.PaymentService;
import org.noep.sa1.payment.PaymentViews.OrderView;
import org.noep.sa1.registration.RegistrationDtos.AuthorizationView;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Exam applications (candidate)")
@RestController
@RequestMapping("/api/applications")
@RequiredArgsConstructor
public class ApplicationController {

    private final ApplicationService service;
    private final PaymentService payments;

    @Operation(summary = "Step 1-2: start an application for an open examination (linked to your NEID)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApplicationDetail create(@Valid @RequestBody CreateApplicationRequest req) {
        return service.create(CurrentPrincipal.candidateId(), req);
    }

    @GetMapping
    public List<ApplicationSummary> mine() {
        return service.list(CurrentPrincipal.candidateId());
    }

    @GetMapping("/{id}")
    public ApplicationDetail get(@PathVariable Long id) {
        return service.get(CurrentPrincipal.candidateId(), id);
    }

    @Operation(summary = "Step 3a: start DigiLocker consent for education/category documents")
    @PostMapping("/{id}/documents/authorize")
    public AuthorizationView authorizeDocuments(@PathVariable Long id) {
        return service.startDocuments(CurrentPrincipal.candidateId(), id);
    }

    @Operation(summary = "Step 3b: DigiLocker returns with code/state (or error=access_denied)")
    @PostMapping("/{id}/documents/callback")
    public ApplicationDetail documentsCallback(@PathVariable Long id, @Valid @RequestBody DocumentsCallbackRequest req) {
        return service.documentsCallback(CurrentPrincipal.candidateId(), id, req);
    }

    @Operation(summary = "Step 4: evaluate eligibility with the exam's active rule version")
    @PostMapping("/{id}/eligibility")
    public ApplicationDetail evaluate(@PathVariable Long id) {
        return service.evaluateEligibility(CurrentPrincipal.candidateId(), id);
    }

    @Operation(summary = "Step 5: save examination city preferences in priority order")
    @PutMapping("/{id}/city-preferences")
    public ApplicationDetail preferences(@PathVariable Long id, @Valid @RequestBody CityPreferencesRequest req) {
        return service.savePreferences(CurrentPrincipal.candidateId(), id, req);
    }

    @Operation(summary = "Step 6: calculate the fee on the server from the exam's fee rules")
    @PostMapping("/{id}/fee")
    public ApplicationDetail fee(@PathVariable Long id) {
        return service.assessFee(CurrentPrincipal.candidateId(), id);
    }

    @Operation(summary = "Step 6b: confirm a zero-fee (waiver) application – no payment transaction is created")
    @PostMapping("/{id}/fee-waiver")
    public ApplicationDetail waiver(@PathVariable Long id) {
        return service.confirmFeeWaiver(CurrentPrincipal.candidateId(), id);
    }

    @Operation(summary = "Step 7: create (or reuse) a payment order. Requires an Idempotency-Key header; the amount is taken from the server-side fee assessment")
    @PostMapping("/{id}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderView createPayment(@PathVariable Long id, @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return payments.createOrder(CurrentPrincipal.candidateId(), id, idempotencyKey);
    }

    @Operation(summary = "Step 8: submit the application (only when every requirement is met)")
    @PostMapping("/{id}/submit")
    public ApplicationDetail submit(@PathVariable Long id) {
        return service.submit(CurrentPrincipal.candidateId(), id);
    }
}
