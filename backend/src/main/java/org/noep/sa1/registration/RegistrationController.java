package org.noep.sa1.registration;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.noep.sa1.registration.RegistrationDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Registration (one-time)")
@RestController
@RequestMapping("/api/registration")
@RequiredArgsConstructor
public class RegistrationController {

    private final RegistrationService service;

    @Operation(summary = "Step 1: start registration and request an Aadhaar OTP (mock UIDAI)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SessionView initiate(@Valid @RequestBody InitiateRequest req) {
        return service.initiate(req);
    }

    @GetMapping("/{id}")
    public SessionView get(@PathVariable String id) {
        return service.get(id);
    }

    @Operation(summary = "Step 2: verify the Aadhaar OTP")
    @PostMapping("/{id}/verify-otp")
    public SessionView verifyOtp(@PathVariable String id, @Valid @RequestBody VerifyOtpRequest req) {
        return service.verifyOtp(id, req);
    }

    @Operation(summary = "Step 3a: start DigiLocker consent for the verified profile")
    @PostMapping("/{id}/digilocker/authorize")
    public AuthorizationView startDigiLocker(@PathVariable String id) {
        return service.startDigiLocker(id);
    }

    @Operation(summary = "Step 3b: DigiLocker returns here with code/state (or error=access_denied)")
    @PostMapping("/{id}/digilocker/callback")
    public SessionView digiLockerCallback(@PathVariable String id, @Valid @RequestBody DigiLockerCallbackRequest req) {
        return service.digiLockerCallback(id, req);
    }

    @Operation(summary = "Step 4: confirm profile, set password and receive the permanent NEID")
    @PostMapping("/{id}/complete")
    public CompletionView complete(@PathVariable String id, @Valid @RequestBody CompleteRequest req) {
        return service.complete(id, req);
    }
}
