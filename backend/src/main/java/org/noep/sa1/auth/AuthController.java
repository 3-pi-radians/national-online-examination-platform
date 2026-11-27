package org.noep.sa1.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.CurrentPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Tag(name = "Authentication")
@RestController
@RequiredArgsConstructor
public class AuthController {

    private final AuthService auth;

    public record LoginRequest(@NotBlank @Size(max = 120) String loginId, @NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "LoginRequest[loginId=" + loginId + ", password=***]";
        }
    }

    @Operation(summary = "Candidate login with NEID or registered e-mail + password (no repeated eKYC)")
    @PostMapping("/api/auth/login")
    public AuthService.LoginResult login(@Valid @RequestBody LoginRequest req) {
        return auth.loginCandidate(req.loginId(), req.password());
    }

    @Operation(summary = "Administrator login")
    @PostMapping("/api/admin/auth/login")
    public AuthService.LoginResult adminLogin(@Valid @RequestBody LoginRequest req) {
        return auth.loginAdmin(req.loginId(), req.password());
    }

    @PostMapping("/api/auth/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        AuthPrincipal p = CurrentPrincipal.require();
        String header = request.getHeader("Authorization");
        auth.logout(header == null ? null : header.substring(7).trim(), p);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/auth/me")
    public Map<String, Object> me() {
        AuthPrincipal p = CurrentPrincipal.require();
        return Map.of("type", p.type().name(), "id", p.id(), "displayName", p.displayName(),
                "authorities", p.authorities());
    }
}
