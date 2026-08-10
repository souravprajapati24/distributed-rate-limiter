package com.ratelimiter.config;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
@SecurityScheme(
        name = "Bearer Authentication",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "JWT Bearer token. Obtain by calling POST /api/v1/auth/login"
)
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("RateGuard - Distributed Rate Limiting & Quota Tier Enforcement System")
                        .version("1.0.0")
                        .description( "RateGuard is a production-grade, multi-tenant rate limiting and quota enforcement " +
                                "platform designed for horizontally scaled services. It provides distributed request " +
                                "control using Redis-backed atomic operations and supports four configurable enforcement " +
                                "algorithms: Fixed Window, Sliding Window, Token Bucket, and Leaky Bucket.\n\n" +
                                "### Platform Capabilities\n" +
                                "- **Multi-Tenancy** - Independent rate limits, quota tiers, and policies per tenant\n" +
                                "- **Distributed Enforcement** - Atomic Redis operations and Lua scripts for consistent " +
                                "rate-limit decisions under concurrent load\n" +
                                "- **Quota Management** - Configurable tiers, per-endpoint overrides, burst policies, " +
                                "and soft-limit warnings\n" +
                                "- **Tenant Administration** - Tenant registration, suspension, API key rotation, and lifecycle management\n" +
                                "- **Audit & Analytics** - Asynchronous Kafka-based decision logging with PostgreSQL persistence\n" +
                                "- **Observability** - Prometheus metrics and Grafana dashboards for monitoring enforcement and system performance\n\n" +
                                "### Enforcement Algorithms\n" + "- **Fixed Window** - Efficient request counting within fixed time intervals\n" +
                                "- **Sliding Window** - Rolling-window enforcement for improved request distribution\n" +
                                "- **Token Bucket** - Sustained rate control with configurable burst capacity\n" +
                                "- **Leaky Bucket** - Controlled request processing through a virtual queue model\n\n" +
                                "### Authentication & Authorization\n" + "Protected API endpoints require a JWT Bearer token. Authenticate through " +
                                "`POST /api/v1/auth/login` and use the returned token with the **Authorize** button " +
                                "to access protected resources.\n\n" +
                                "- **ADMIN** - Full administrative access to tenants, tiers, quotas, API keys, and operational controls\n" +
                                "- **OPERATOR** - Read-only access to tenants, tiers, usage, and audit information\n\n" + "### Operational Visibility\n" +
                                "RateGuard exposes metrics covering request throughput, allowed and denied requests, " +
                                "soft-limit warnings, and Redis/Lua execution latency. Grafana dashboards provide " +
                                "real-time visibility into rate-limit behavior and system performance." )
                        .contact(new Contact()
                                .name("Support Team")
                                .email("sourav7206672617@gmail.com")
                        )

                )
                .servers(List.of(
                        new Server()
                                .url("http://localhost:8080")
                                .description("Local development server"),
                        new Server()
                                .url("https://rateguard.souravp.tech")
                                .description("Production server")
                ));
    }
}