package org.noep.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI noepOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("NOEP – Candidate Registration & Exam Application API (SA1 / M1)")
                        .version("1.0.0")
                        .description("""
                                One-time candidate registration (mock UIDAI OTP + mock DigiLocker), permanent NEID,
                                exam applications with configurable eligibility, fee calculation and mock payments.
                                External systems are simulated by the SA4 integration gateway mock providers.
                                Use POST /api/auth/login (candidate) or /api/admin/auth/login (admin) and pass the
                                returned token as 'Authorization: Bearer <token>'."""))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}
