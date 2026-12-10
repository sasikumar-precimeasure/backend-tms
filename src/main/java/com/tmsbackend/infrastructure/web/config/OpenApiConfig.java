package com.tmsbackend.infrastructure.web.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.context.annotation.Configuration;

// Swagger UI metadata only - whether docs are served at all is decided by
// springdoc.*.enabled (SWAGGER_ENABLED) in application.yaml. The "bearerAuth"
// requirement is applied globally so the Authorize button's JWT (from
// POST /tms/api/auth/login) is sent on every "Try it out" call; the public
// auth endpoints simply ignore it.
@Configuration
@OpenAPIDefinition(
        info = @Info(title = "TMS Backend API", version = "v1"),
        security = @SecurityRequirement(name = "bearerAuth"))
@SecurityScheme(
        name = "bearerAuth",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT")
// Used only by the Modbus gateway on POST /tms/api/readings/batch.
@SecurityScheme(
        name = "ingestKey",
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-Ingest-Key")
public class OpenApiConfig {
}
