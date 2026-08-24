# RateGuard - Distributed Rate Limiting & Quota Tier Enforcement System

A production-deployed, multi-tenant rate limiting and quota tier enforcement system built with Java 21 and Spring Boot. The system enforces tenant-specific API quotas using four Redis-backed algorithms, persists configuration and audit data in PostgreSQL, publishes audit events asynchronously through Kafka, and exposes operational metrics through Prometheus and Grafana.

**Repository:** https://github.com/souravprajapati24/distributed-rate-limiter  
**Production API:** https://rateguard.souravp.tech/  
**Swagger / OpenAPI:** https://rateguard.souravp.tech/swagger-ui/index.html  
**Grafana:** https://grafana.souravp.tech

**Deployment window:** 09/08/2026 – 13/08/2026  
**Production status:** Offline / Decommissioned
**Notes**:The deployment window closed on 13/08/2026. The application was successfully torn down to prevent unnecessary cloud resource consumption and stop credit usage.

---

## Table of Contents

- [What This Project Does](#what-this-project-does)
- [Architecture](#architecture)
- [Core Features](#core-features)
- [Rate Limiting Algorithms](#rate-limiting-algorithms)
- [Active Quota Tiers](#active-quota-tiers)
- [Request Enforcement Flow](#request-enforcement-flow)
- [Multi-Tenant Configuration](#multi-tenant-configuration)
- [Redis Design](#redis-design)
- [PostgreSQL and Flyway](#postgresql-and-flyway)
- [Kafka Audit Pipeline](#kafka-audit-pipeline)
- [Security](#security)
- [Observability](#observability)
- [REST API](#rest-api)
- [Local Development](#local-development)
- [Environment Configuration](#environment-configuration)
- [Running Tests](#running-tests)
- [Load Testing](#load-testing)
- [Production Deployment](#production-deployment)
- [CI/CD](#cicd)
- [Production Validation](#production-validation)
- [Project Structure](#project-structure)
- [Engineering Decisions](#engineering-decisions)
- [Limitations and Scope](#limitations-and-scope)
- [License](#license)

---

## What This Project Does

Rate limiting is a distributed-systems problem when multiple application instances need to enforce the same quota.

An instance-local counter such as a Java `HashMap` or `ConcurrentHashMap` works only inside one JVM. Once the application is horizontally scaled, different instances can make independent decisions for the same tenant.

This platform moves the enforcement state to Redis and executes the rate-limit decision through Redis Lua scripts. The decision is therefore made against shared state and the critical read-modify-write operations are executed atomically by Redis.

PostgreSQL is intentionally kept out of the request enforcement hot path. It stores tenant configuration, quota tiers, overrides, API-key rotation history, audit records, and usage summaries. Redis stores the state required for real-time enforcement and also caches tenant configuration.

Kafka decouples audit-event publication from audit persistence so that PostgreSQL writes do not have to happen synchronously inside the request enforcement path.

---

## Architecture

```text
                         ┌─────────────────────────┐
                         │       Client / k6        │
                         └────────────┬────────────┘
                                      │ HTTPS
                                      ▼
                         ┌─────────────────────────┐
                         │   NGINX Reverse Proxy   │
                         │   TLS termination       │
                         │   Login request limit   │
                         └────────────┬────────────┘
                                      │ HTTP
                                      ▼
┌─────────────────────────────────────────────────────────────────┐
│                       Spring Boot Application                   │
│                                                                 │
│  JWT Security → RateLimitFilter → Tenant Resolution             │
│                              │                                  │
│                              ▼                                  │
│                     Tenant Config Cache                         │
│                              │                                  │
│                  ┌───────────┴───────────┐                      │
│                  │                       │                      │
│              Redis HIT              Redis MISS                  │
│                  │                       │                      │
│                  │                 PostgreSQL                   │
│                  │                       │                      │
│                  └───────────┬───────────┘                      │
│                              ▼                                  │
│                     AlgorithmSelector                           │
│                              │                                  │
│          ┌───────────┬───────┼────────┬────────────┐            │
│          ▼           ▼       ▼        ▼            │            │
│       Fixed       Sliding  Token    Leaky          │            │
│       Window      Window   Bucket   Bucket          │            │
│          └───────────┴───────┼────────┴─────────────┘            │
│                              ▼                                  │
│                       Redis Lua Script                          │
│                              │                                  │
│                    ALLOW / DENY decision                        │
│                              │                                  │
│                ┌─────────────┴─────────────┐                    │
│                ▼                           ▼                    │
│          HTTP response              Async audit event            │
│                │                           │                    │
└────────────────┼───────────────────────────┼────────────────────┘
                 │                           ▼
                 │                    ┌─────────────┐
                 │                    │    Kafka    │
                 │                    └──────┬──────┘
                 │                           ▼
                 │                    ┌─────────────┐
                 │                    │ Audit       │
                 │                    │ Consumer    │
                 │                    └──────┬──────┘
                 │                           ▼
                 │                    ┌─────────────┐
                 │                    │ PostgreSQL  │
                 │                    │ Audit Log   │
                 │                    └─────────────┘
                 │
                 ▼
        Prometheus / Grafana
```

### Production topology

The current production deployment runs on an Azure VM using Docker Compose. NGINX provides the public HTTPS entry point and reverse-proxies traffic to the Spring Boot application and Grafana.

Production services:

- Azure VM
- NGINX
- Spring Boot
- PostgreSQL 15
- Redis 7
- Apache Kafka
- Zookeeper
- Prometheus
- Grafana
- Docker Compose
- HTTPS/TLS

The production Compose configuration keeps internal services off public host ports and exposes the public entry points through NGINX.

---

## Core Features

### Distributed Rate Limiting

- Four rate limiting algorithms:
  - Fixed Window
  - Sliding Window
  - Token Bucket
  - Leaky Bucket
- Redis Lua scripts for atomic enforcement operations
- Per-tenant and per-endpoint enforcement state
- Tenant isolation
- `200` responses for allowed requests
- `429 Too Many Requests` for hard-limit violations
- `Retry-After` response header for rate-limit rejection
- `X-RateLimit-*` response headers containing enforcement information
- Configurable hard and soft limits

### Multi-Tenant Quotas

- Tenant registration
- SHA-256 API-key hashing
- Tenant status management
- Tier assignment
- Per-endpoint quota overrides
- API-key rotation
- Redis-backed tenant configuration cache
- 30-second tenant configuration cache TTL
- Cache invalidation after configuration changes

### Administration

- JWT-based authentication
- ADMIN and OPERATOR roles
- Tenant management
- Quota-tier management
- Usage inspection
- Usage history
- Audit-log querying
- API-key rotation

### Audit and Analytics

- Asynchronous Kafka audit-event publishing
- Manual Kafka acknowledgment
- Three consumer threads
- Audit dead-letter topic
- PostgreSQL audit persistence
- Hourly usage aggregation
- Paginated usage history
- Paginated audit-log queries

### Observability

- Spring Boot Actuator
- Micrometer
- Prometheus
- Grafana
- Custom rate-limiter metrics
- Redis/Lua enforcement timing
- Tenant-cache hit/miss metrics
- Allowed/denied decision metrics
- Soft-warning metrics
- Dashboard provisioned through Docker Compose

### Production Operations

- Dockerized application
- Docker Compose local stack
- Production Docker Compose override
- NGINX reverse proxy
- HTTPS/TLS
- Login endpoint protection at NGINX
- Public Prometheus endpoint blocked by NGINX
- GitHub Actions build/test/deploy pipeline
- Azure VM deployment

---

## Rate Limiting Algorithms

| Algorithm | Redis State | Main Use |
|---|---|---|
| Fixed Window | Redis string counter | Simple fixed request quota |
| Sliding Window | Redis sorted set | More precise rolling-window enforcement |
| Token Bucket | Redis hash | Controlled burst traffic |
| Leaky Bucket | Redis hash | Smooth request admission for downstream protection |

### Fixed Window

Requests are grouped into fixed time windows. A Redis counter is incremented for each request in the current window.

The implementation uses a Lua script so incrementing the counter, establishing its expiry, and making the allow/deny decision happen as one Redis-side operation.

### Sliding Window

Request timestamps are stored in a Redis sorted set. The Lua script removes timestamps outside the active window, counts the remaining requests, and admits the request only when the configured limit allows it.

The project also includes a boundary-burst comparison test demonstrating the difference between Fixed Window and Sliding Window behavior.

### Token Bucket

The bucket stores token state in a Redis hash. Tokens refill lazily based on elapsed time rather than requiring a background refill thread.

The configured burst multiplier determines the bucket capacity.

### Leaky Bucket

The leaky bucket stores queue state in Redis and drains at the configured leak rate. This is useful when the objective is to smooth admission toward a downstream service rather than simply count requests over a time window.

---

## Active Quota Tiers

The following tiers are currently seeded in the running system.

| Tier | Algorithm | Limit | Window | Burst | Limit Type |
|---|---|---:|---:|---:|---|
| `FREE` | Fixed Window | 100 req | 60 sec | 1x | HARD |
| `STARTER` | Sliding Window | 1,000 req | 60 sec | 1x | HARD |
| `GROWTH` | Token Bucket | 10,000 req | 60 sec | 2x | HARD |
| `ENTERPRISE` | Token Bucket | 100,000 req | 60 sec | 3x | SOFT |
| `INTERNAL_DOWNSTREAM` | Leaky Bucket | 50 queue capacity | 60 sec | 1x | HARD |

`INTERNAL_DOWNSTREAM` uses a configured leak rate of **5 requests/second**.

### Soft Limit behavior

A `SOFT` limit does not reject the request when the configured threshold is exceeded. The event is recorded as a soft-warning decision and the request continues.

A `HARD` limit rejects an exceeded request with `429 Too Many Requests`.

---

## Request Enforcement Flow

For a protected request:

1. The client sends an API key using the `X-Api-Key` header.
2. `RateLimitFilter` hashes the API key with SHA-256.
3. `TenantCacheService` attempts to resolve the tenant configuration from Redis.
4. On a cache hit, the cached configuration is used.
5. On a cache miss, the tenant and active overrides are loaded from PostgreSQL and cached in Redis.
6. The tenant's configured algorithm is selected by `AlgorithmSelector`.
7. The selected algorithm executes its Redis Lua script.
8. Redis returns the rate-limit decision and remaining quota information.
9. The filter adds rate-limit response headers.
10. The request is either allowed to continue or rejected.
11. An audit event is published asynchronously for persistence.

PostgreSQL is therefore not queried for every rate-limit decision when the tenant configuration is already cached.

---

## Multi-Tenant Configuration

Tenant configuration is represented by:

- Tenant
- Quota Tier
- Tenant Quota Override

A tenant normally inherits the configuration of its assigned tier. Endpoint-specific overrides can replace the tier's request limit, window size, algorithm, and/or enforcement type where configured.

The cache key is based on the SHA-256 API-key hash:

```text
tenant:config:<api-key-hash>
```

The configured cache TTL is **30 seconds**.

Configuration changes invalidate the relevant cache entry so that subsequent requests do not continue using stale configuration until the normal TTL expires.

---

## Redis Design

Redis is used for both tenant configuration caching and runtime rate-limit state.

### Tenant configuration cache

```text
tenant:config:<api-key-hash>
```

Value:

```text
Serialized TenantConfigCache JSON
```

TTL:

```text
30 seconds
```

### Fixed Window

```text
rl:fw:<tenant-id>:<endpoint>:<window-start>
```

Data type:

```text
STRING
```

### Sliding Window

```text
rl:sw:<tenant-id>:<endpoint>
```

Data type:

```text
SORTED SET
```

Scores represent request timestamps.

### Token Bucket

```text
rl:tb:<tenant-id>:<endpoint>
```

Data type:

```text
HASH
```

The hash stores token state and the timestamp required for lazy refill.

### Leaky Bucket

```text
rl:lb:<tenant-id>:<endpoint>
```

Data type:

```text
HASH
```

The hash stores queue state and the timestamp required for leak calculations.

---

## Why Lua Scripts?

A distributed rate limiter cannot safely implement the decision as separate client-side operations such as:

```text
GET counter
check counter
INCR counter
```

Two concurrent requests can observe the same value before either request updates it.

The project instead sends the enforcement operation to Redis as a Lua script. Redis executes the script atomically, preventing another Redis command from interleaving with the script's operations.

The four algorithm implementations each load their corresponding script from:

```text
src/main/resources/lua/
├── fixed_window.lua
├── sliding_window.lua
├── token_bucket.lua
└── leaky_bucket.lua
```

---

## PostgreSQL and Flyway

PostgreSQL stores persistent configuration and analytical data.

The schema includes:

- `quota_tiers`
- `tenants`
- `tenant_quota_overrides`
- `rate_limit_audit_log`
- `usage_summaries`
- `api_key_rotations`
- `admin_users`

Flyway owns database schema evolution. The current migration sequence is:

```text
V1  create enums and quota tiers
V2  create tenants
V3  create tenant quota overrides
V4  create rate limit audit log
V5  create usage summaries
V6  create API key rotations
V7  create updated_at triggers
V8  seed quota tiers
V9  seed leaky bucket tier
V10 add soft-warned decision
V11 change client IP to varchar
V12 create admin users
V13 seed admin user
```

Hibernate is configured with:

```text
ddl-auto=validate
```

so Hibernate validates the schema rather than creating or modifying it.

---

## Kafka Audit Pipeline

Rate-limit decisions can produce audit events without making PostgreSQL persistence part of the synchronous enforcement path.

```text
RateLimitFilter
      │
      ▼
AuditEventPublisher
      │
      ▼
Kafka topic: rate-limit-audit
      │
      ▼
AuditConsumer
      │
      ▼
PostgreSQL rate_limit_audit_log
```

The application also configures:

```text
rate-limit-audit-dlt
```

for failed audit processing.

Kafka producer configuration includes:

- `acks=all`
- idempotence enabled
- retries
- constrained in-flight requests

The consumer uses:

- manual acknowledgment
- `enable-auto-commit=false`
- consumer group `rate-limit-audit-consumer`
- concurrency of 3

---

## Security

### API-key authentication

Tenant requests use:

```http
X-Api-Key: <TENANT_API_KEY>
```

The application does not use the plaintext API key as the database lookup value. It hashes the supplied key with SHA-256 and resolves the tenant using the resulting hash.

### JWT authentication

Administrative APIs use stateless JWT authentication.

The login endpoint is:

```http
POST /api/v1/auth/login
```

The resulting JWT is supplied as:

```http
Authorization: Bearer <JWT_TOKEN>
```

### Roles

The application defines:

- `ADMIN`
- `OPERATOR`

Administrative write operations require `ADMIN`. Read operations for tenants, tiers, usage, and audit data are available to `ADMIN` and `OPERATOR` according to the security configuration.

### Public endpoints

The application permits:

```text
POST /api/v1/auth/login
GET  /api/v1/test
/v3/api-docs/**
/swagger-ui/**
/swagger-ui.html
/actuator/**
```

The production NGINX configuration additionally blocks the public Prometheus endpoint.

### Credential handling

Credentials must not be committed to Git.

Use environment variables or the production `.env.prod` file for:

- PostgreSQL credentials
- Grafana credentials
- JWT secret
- tenant API keys used by load tests

Credential values are intentionally not documented in this README.

---

## Observability

Prometheus scrapes:

```text
/actuator/prometheus
```

with a configured scrape interval of **5 seconds** for the rate-limiter application.

Grafana is provisioned with the project's Prometheus datasource and rate-limiter dashboard.

The verified dashboard includes panels for:

- Request rate by algorithm
- Denial rate
- Soft-warned rate
- Redis/Lua latency percentiles
- Tenant configuration cache hit rate
- Redis failover events

The Grafana dashboard is currently available in production at:

https://grafana.souravp.tech

Authentication is required.

---

## REST API

The API is versioned under:

```text
/api/v1
```

### Authentication

| Method | Endpoint | Purpose |
|---|---|---|
| `POST` | `/api/v1/auth/login` | Authenticate an admin user and obtain JWT |
| `POST` | `/api/v1/auth/register` | Register an admin user |

### Tenants

| Method | Endpoint | Purpose |
|---|---|---|
| `POST` | `/api/v1/tenants` | Register tenant |
| `GET` | `/api/v1/tenants/{id}` | Retrieve tenant |
| `PATCH` | `/api/v1/tenants/{id}/tier` | Assign quota tier |
| `POST` | `/api/v1/tenants/{id}/suspend` | Suspend tenant |
| `POST` | `/api/v1/tenants/{id}/reactivate` | Reactivate tenant |
| `POST` | `/api/v1/tenants/{id}/rotate-key` | Rotate tenant API key |
| `POST` | `/api/v1/tenants/{id}/overrides` | Create quota override |
| `GET` | `/api/v1/tenants/{id}/overrides` | List active overrides |
| `DELETE` | `/api/v1/tenants/{id}/overrides/{overrideId}` | Deactivate override |

### Quota tiers

| Method | Endpoint | Purpose |
|---|---|---|
| `POST` | `/api/v1/tiers` | Create tier |
| `GET` | `/api/v1/tiers` | List tiers |
| `GET` | `/api/v1/tiers/{id}` | Retrieve tier |
| `PUT` | `/api/v1/tiers/{id}` | Update tier |

### Usage

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/v1/usage/{tenantId}` | Read current tenant usage |
| `GET` | `/api/v1/usage/{tenantId}/history` | Read paginated usage history |

Usage history supports:

- `granularity`
- `from`
- `to`
- `page`
- `size`

### Audit

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/v1/audit` | Query paginated audit events |

Audit queries support:

- `tenantId`
- `decision`
- `from`
- `to`
- `page`
- `size`

### Rate-limit test endpoint

```http
GET /api/v1/test
```

This endpoint is intentionally available without JWT authentication so that rate-limit behavior can be tested directly with a tenant API key.

Example:

```bash
curl -i \
  -H "X-Api-Key: <TENANT_API_KEY>" \
  https://rateguard.souravp.tech/api/v1/test
```

---

## Local Development

### Prerequisites

Install:

- Java 21
- Docker
- Docker Compose
- Git
- k6 if you want to run load tests

Maven is provided through the Maven Wrapper, so a separate Maven installation is not required.

### Clone the repository

```bash
git clone https://github.com/souravprajapati24/distributed-rate-limiter.git
cd distributed-rate-limiter
```

### Configure environment variables

Copy the environment template:

```bash
cp env.example .env
```

On Windows PowerShell:

```powershell
Copy-Item env.example .env
```

Populate the required values in `.env`.

The application reads:

```text
POSTGRES_DB
POSTGRES_USER
POSTGRES_PASSWORD

DB_URL
DB_USER
DB_PASS

REDIS_HOST
REDIS_PORT

KAFKA_BOOTSTRAP

GRAFANA_ADMIN_USER
GRAFANA_ADMIN_PASSWORD

SPRING_PROFILES_ACTIVE

JWT_SECRET
```

Do not commit `.env`.

### Start the complete local stack

```bash
docker compose up -d --build
```

This starts:

```text
PostgreSQL
Redis
Zookeeper
Kafka
Prometheus
Grafana
Spring Boot application
```

### Check containers

```bash
docker compose ps
```

### Check application health

```bash
curl http://localhost:8080/actuator/health
```

Expected healthy status:

```json
{"status":"UP"}
```

### Local service endpoints

```text
Spring Boot: http://localhost:8080
Swagger UI: http://localhost:8080/swagger-ui/index.html
Prometheus: http://localhost:9090
Grafana: http://localhost:3000
PostgreSQL: localhost:5432
Redis: localhost:6379
Kafka: localhost:9092
Zookeeper: localhost:2181
```

### Stop the stack

```bash
docker compose down
```

To also remove persistent Docker volumes:

```bash
docker compose down -v
```

---

## Environment Configuration

The repository includes:

```text
env.example
```

The file documents the environment-variable names without storing secrets.

For local development, the default Spring configuration also provides development defaults for the database, Redis, Kafka, and JWT settings. For any shared or production environment, explicitly configure the environment variables instead of relying on defaults.

The production deployment uses a separate `.env.prod` file on the Azure VM. That file is not stored in Git.

---

## Running Tests

The project uses JUnit 5 and Testcontainers.

Testcontainers dependencies include:

- PostgreSQL
- Kafka
- Redis
- JUnit Jupiter

Run the complete Maven verification lifecycle:

```bash
./mvnw verify
```

On Windows:

```powershell
.\mvnw.cmd verify
```

### Test coverage in the repository

The current test suite covers:

#### Algorithm tests

- Fixed Window
- Sliding Window
- Token Bucket
- Leaky Bucket
- Concurrent enforcement
- Tenant/endpoint isolation
- Fixed Window boundary-burst behavior
- Sliding Window comparison

#### Security tests

- Successful JWT login
- Invalid credentials
- Unknown user
- Missing JWT
- Valid admin JWT
- Expired JWT
- Authorization checks
- Protected registration
- Rate-limited endpoint with API key authentication

#### End-to-end algorithm selection

The test suite verifies that seeded tiers select the intended algorithm:

```text
FREE               → FIXED_WINDOW
STARTER            → SLIDING_WINDOW
GROWTH              → TOKEN_BUCKET
INTERNAL_DOWNSTREAM → LEAKY_BUCKET
```

It also verifies that tenants using different algorithms do not interfere with each other's enforcement state.

#### Redis failure behavior

Integration tests cover both configured failure strategies:

```text
OPEN   → requests are allowed through when Redis is unavailable
CLOSED → requests return service-unavailable behavior when Redis is unavailable
```

#### Audit pipeline

The Kafka-to-PostgreSQL audit consumer has an integration test covering persistence of published audit events.

---

## Load Testing

The repository contains:

```text
loadtest/enforcement.js
```

The script randomly selects among four configured tenant API keys and sends requests to:

```text
/api/v1/test
```

It accepts both `200` and `429` as valid rate-limiter outcomes and verifies that the `X-RateLimit-Algorithm` header is present.

The script reads these environment variables:

```text
BASE_URL
FREE_KEY
STARTER_KEY
GROWTH_KEY
LEAKY_KEY
```

### Local load-test example

```bash
BASE_URL=http://localhost:8080 \
FREE_KEY=<FREE_API_KEY> \
STARTER_KEY=<STARTER_API_KEY> \
GROWTH_KEY=<GROWTH_API_KEY> \
LEAKY_KEY=<LEAKY_API_KEY> \
k6 run --vus 100 --duration 60s loadtest/enforcement.js
```

On Windows PowerShell:

```powershell
$env:BASE_URL="http://localhost:8080"
$env:FREE_KEY="<FREE_API_KEY>"
$env:STARTER_KEY="<STARTER_API_KEY>"
$env:GROWTH_KEY="<GROWTH_API_KEY>"
$env:LEAKY_KEY="<LEAKY_API_KEY>"

k6 run --vus 100 --duration 60s loadtest/enforcement.js
```

Only credential values are represented as placeholders above.

---

## Production Deployment

The application is deployed on an Azure VM.

Production services are orchestrated with:

```text
docker-compose.yml
docker-compose.prod.yml
```

The production Compose configuration:

- removes public host-port exposure for internal services
- exposes internal services only to the Docker network
- runs containers with restart policies
- enables the `prod` Spring profile
- adds an application health check
- starts NGINX as the public reverse proxy

### Production request path

```text
Internet
   │
   ▼
HTTPS :443
   │
   ▼
NGINX
   │
   ├── rateguard.souravp.tech
   │          │
   │          ▼
   │      Spring Boot :8080
   │
   └── grafana.souravp.tech
              │
              ▼
          Grafana :3000
```

HTTP traffic is redirected to HTTPS.

TLS is configured for TLS 1.2 and TLS 1.3.

### NGINX protections

The production NGINX configuration includes:

- HTTP → HTTPS redirect
- TLS termination
- security headers
- login endpoint rate limiting
- Prometheus endpoint blocking
- proxy timeouts
- response buffering configuration
- Grafana WebSocket support
- NGINX version hiding

The login endpoint is additionally protected at NGINX with:

```text
5 requests/minute
burst=10
nodelay
```

---

## CI/CD

GitHub Actions is configured in:

```text
.github/workflows/ci.yml
```

### Build and test workflow

For pushes and pull requests targeting `main`, the pipeline:

1. Checks out the repository.
2. Sets up Java 21 using Temurin.
3. Starts PostgreSQL as a GitHub Actions service.
4. Runs:

```bash
./mvnw -B verify
```

5. Builds the Docker image.
6. Uploads Maven test reports.

### Production deployment workflow

A successful `build-and-test` job is followed by the deployment job for pushes to `main`.

The deployment workflow:

1. Authenticates to Azure.
2. Invokes an Azure VM command.
3. Fetches and resets the VM repository to `origin/main`.
4. Validates the production environment file.
5. Validates the Docker Compose configuration.
6. Rebuilds and restarts the production stack.
7. Checks that `rl-app` is running.
8. Calls the production health endpoint.
9. Fails the deployment if the health check fails.

The current CI/CD workflow is passing on `main` and includes build, test, and VM deployment.

---

## Production Validation

The current production deployment was load-tested against the live Azure VM through:

```text
https://rateguard.souravp.tech
```

The production tests were executed with k6 at:

```text
1 VU
50 VU
100 VU
150 VU
```

Each load level ran for 60 seconds.

### Production results

| Load | Requests | Throughput | HTTP p50 | HTTP p95 | HTTP p99 | Redis/Lua p50 | Redis/Lua p95 | Redis/Lua p99 | HTTP Errors |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 VU | 460 | 7.66 req/s | 128.24 ms | 145.61 ms | 162.38 ms | ~0.6–1.1 ms | ~2.0–2.6 ms | ~3.5 ms | 0% |
| 50 VU | 22,529 | 374.67 req/s | 124.19 ms | 175.02 ms | 310.76 ms | ~1–4 ms | ~11 ms | ~21 ms | 0% |
| 100 VU | 43,703 | 726.41 req/s | 125.59 ms | 207.25 ms | 286.74 ms | ~0.8–1 ms | ~5–6 ms | ~10 ms | 0% |
| 150 VU | 60,229 | 1,001.24 req/s | 128 ms | 282 ms | 337 ms | ~1–2 ms | ~8 ms | ~13–14 ms | 0% |

Across all production tests:

- **126,961 HTTP requests completed**
- **253,382 functional checks passed**
- **0% HTTP failure rate**
- No connection-refused errors were observed
- No timeout errors were observed
- No out-of-memory condition was observed
- No Redis failover events were observed
- Kafka audit processing drained after the tests without persistent backlog
- Grafana dashboard panels were verified

### HTTP vs. Redis/Lua latency

The **HTTP latency** above is end-to-end request latency observed by k6. It includes the production request path through HTTPS, NGINX, Spring Boot, rate-limit enforcement, and the rest of the request processing.

The **Redis/Lua latency** is the rate-limiter hot-path timing exposed through the application's Prometheus/Grafana metrics. It measures the Redis-backed enforcement operation separately from the end-to-end HTTP request.

At the highest tested production load of **150 VUs**, the measured values were:

- HTTP p50: **128 ms**
- HTTP p95: **282 ms**
- HTTP p99: **337 ms**
- Redis/Lua p50: **~1–2 ms**
- Redis/Lua p95: **~8 ms**
- Redis/Lua p99: **~13–14 ms**

These are reported as measured values from the production load-test report. No latency target is claimed.

### Production stability conclusion

The production load tests showed that the deployed system remained **stable throughout the tested 1–150 VU range**.

Across all four production load levels, the system recorded **0% HTTP errors** and **100% functional validation checks passed**. The tests also showed no connection-refused errors, timeout errors, Redis failover events, or persistent Kafka backlog.

The results demonstrate successful request processing, correct rate-limit validation, healthy cache behavior, and a functioning asynchronous audit pipeline under the tested production load.

The results are reported as measured; no latency target is claimed here.

---

## Local Validation

### Local load-test results

A separate load test was run against the Dockerized local deployment with:

```text
100 VUs
60 seconds
```

The measured result was:

| Load | Requests | Throughput | HTTP p50 | HTTP p95 | HTTP p99 | HTTP Errors |
|---:|---:|---:|---:|---:|---:|---:|
| 100 VUs | 562,909 | ~9,380 req/s | 9.93 ms | 16.91 ms | 22.01 ms | 0% |

The local test completed with **0% failures**.

The local benchmark is useful for validating the behavior and performance of the Dockerized development stack. It is separate from the production validation results and should not be interpreted as a production-capacity guarantee.

---

## Project Structure

```text
distributed-rate-limiter/
├── .github/
│   └── workflows/
│       └── ci.yml
│
├── grafana/
│   └── provisioning/
│       ├── dashboards/
│       │   ├── dashboard-provider.yml
│       │   └── rate-limiter-dashboard.json
│       └── datasources/
│           └── prometheus.yml
│
├── loadtest/
│   └── enforcement.js
│
├── nginx/
│   └── nginx.conf
│
├── src/
│   ├── main/
│   │   ├── java/com/ratelimiter/
│   │   │   ├── algorithm/
│   │   │   │   ├── AlgorithmSelector.java
│   │   │   │   ├── FixedWindowAlgorithm.java
│   │   │   │   ├── LeakyBucketAlgorithm.java
│   │   │   │   ├── RateLimitAlgorithm.java
│   │   │   │   ├── SlidingWindowAlgorithm.java
│   │   │   │   └── TokenBucketAlgorithm.java
│   │   │   │
│   │   │   ├── config/
│   │   │   │   ├── AsyncConfig.java
│   │   │   │   ├── KafkaConfig.java
│   │   │   │   ├── OpenApiConfig.java
│   │   │   │   ├── PasswordConfig.java
│   │   │   │   ├── RedisConfig.java
│   │   │   │   └── SecurityConfig.java
│   │   │   │
│   │   │   ├── controller/
│   │   │   │   ├── AuditController.java
│   │   │   │   ├── AuthController.java
│   │   │   │   ├── QuotaTierController.java
│   │   │   │   ├── TenantController.java
│   │   │   │   ├── TestingController.java
│   │   │   │   └── UsageController.java
│   │   │   │
│   │   │   ├── domain/
│   │   │   │   ├── entity/
│   │   │   │   └── enums/
│   │   │   │
│   │   │   ├── dto/
│   │   │   │   ├── internal/
│   │   │   │   ├── request/
│   │   │   │   └── response/
│   │   │   │
│   │   │   ├── exception/
│   │   │   ├── filter/
│   │   │   ├── repository/
│   │   │   └── service/
│   │   │       └── audit/
│   │   │
│   │   └── resources/
│   │       ├── application.yml
│   │       ├── application-docker.yml
│   │       ├── db/
│   │       │   └── migration/
│   │       └── lua/
│   │           ├── fixed_window.lua
│   │           ├── sliding_window.lua
│   │           ├── token_bucket.lua
│   │           └── leaky_bucket.lua
│   │
│   └── test/
│       └── java/com/ratelimiter/
│           ├── algorithm/
│           ├── controller/
│           ├── filter/
│           └── service/
│
├── Dockerfile
├── docker-compose.yml
├── docker-compose.prod.yml
├── env.example
├── pom.xml
└── prometheus.yml
```

---

## Engineering Decisions

### Redis for the hot path

Runtime rate-limit state must be shared across application instances. Redis provides shared state with low-latency access and supports the data structures required by the four algorithms.

### Lua for atomic enforcement

The rate-limit decision and state mutation need to be atomic. Lua scripts keep the critical operation inside Redis instead of splitting it into multiple client-server commands.

### PostgreSQL outside the hot path

Tenant configuration and persistent audit information belong in PostgreSQL, while runtime enforcement state belongs in Redis.

Tenant configuration is cached in Redis so repeated requests do not require a PostgreSQL lookup.

### Kafka for asynchronous auditing

Audit persistence is intentionally separated from request enforcement. Kafka provides the asynchronous boundary between decision generation and PostgreSQL persistence.

### Flyway for schema evolution

Database changes are versioned and applied through migrations rather than allowing Hibernate to manage production schema changes.

### Testcontainers

Integration tests use real Redis, PostgreSQL, and Kafka containers rather than relying only on mocks. This allows concurrency, persistence, and messaging behavior to be tested against the actual infrastructure components.

### Virtual threads

The application enables Java virtual threads through Spring Boot configuration, allowing request handling to use Java 21's lightweight concurrency model.

---

## Algorithm Trade-offs

| Algorithm | Strength | Trade-off |
|---|---|---|
| Fixed Window | Simple and efficient | Can admit bursts around window boundaries |
| Sliding Window | More accurate rolling-window behavior | Stores request timestamps and therefore uses more Redis state |
| Token Bucket | Supports configurable bursts and refill | Requires careful capacity/refill configuration |
| Leaky Bucket | Smooths request admission | Queue capacity and drain rate determine behavior |

The repository contains a dedicated boundary comparison test for Fixed Window and Sliding Window behavior.

---

## Limitations and Scope

This repository focuses on the backend rate-limiting platform, including:

- distributed enforcement
- tenant management
- quota configuration
- quota overrides
- audit pipeline
- usage aggregation
- security
- observability
- production deployment
- CI/CD

The current production validation results represent the tested Azure deployment and tested concurrency range. They should not be interpreted as a universal capacity guarantee for every VM size, network condition, traffic pattern, tenant population, or deployment topology.

---

## Useful Production Links

- **Production API:** https://rateguard.souravp.tech/
- **Swagger / OpenAPI:** https://rateguard.souravp.tech/swagger-ui/index.html
- **Grafana:** https://grafana.souravp.tech
- **GitHub Repository:** https://github.com/souravprajapati24/distributed-rate-limiter

Authentication is required for protected administrative APIs and Grafana.

---

## License

This project is maintained as a portfolio/backend engineering project.
