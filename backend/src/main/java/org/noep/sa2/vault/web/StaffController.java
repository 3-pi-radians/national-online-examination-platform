package org.noep.sa2.vault.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.workflow.StaffOnboardingService;
import org.noep.sa2.vault.workflow.StaffOnboardingService.*;
import org.noep.sa2.vault.workflow.VaultDashboardService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** SA2 – staff registration, login and self-service (public endpoints: reference, applications, login). */
@Tag(name = "SA2 – staff onboarding")
@RestController
@RequestMapping("/api/staff")
@RequiredArgsConstructor
public class StaffController {

    private final StaffOnboardingService onboarding;
    private final VaultDashboardService dashboard;

    public record LoginRequest(@NotBlank @Size(max = 200) String email, @NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "LoginRequest[" + email + ", password=***]";
        }
    }

    @Operation(summary = "Subjects, roles, languages and document types for the application form")
    @GetMapping("/reference")
    public Reference reference() {
        return onboarding.reference();
    }

    @Operation(summary = "Apply for an examination-staff role (no access until approved)")
    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public StaffDetail apply(@RequestBody ApplyRequest req) {
        return onboarding.apply(req);
    }

    @PostMapping("/auth/login")
    public LoginResult login(@Valid @RequestBody LoginRequest req) {
        return onboarding.login(req.email(), req.password());
    }

    @GetMapping("/me")
    public StaffDetail me() {
        return onboarding.me();
    }

    @GetMapping("/me/dashboard")
    public Map<String, Object> dashboard() {
        return dashboard.mine();
    }

    @GetMapping("/me/documents/{id}")
    public ResponseEntity<byte[]> myDocument(@PathVariable Long id) {
        return Files.download(onboarding.myDocument(id));
    }
}
