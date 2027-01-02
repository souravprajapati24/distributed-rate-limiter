# RateGuard - Distributed Rate Limiting & Quota Tier Enforcement System

A multi-tenant rate limiting and quota tier enforcement system built with Java 21 and Spring Boot, deployed on AWS (ECS Fargate). The system enforces tenant-specific API quotas using four Redis-backed algorithms, persists configuration and audit data in PostgreSQL, publishes audit events asynchronously through Kafka, and exposes operational metrics through Prometheus and Grafana.

**Repository:** https://github.com/souravprajapati24/distributed-rate-limiter

**Deployment:** AWS, `ap-south-1` (Mumbai): Application Load Balancer, ECS Fargate, RDS, ElastiCache, MSK
**Deployment type:** Temporary demonstration environment  
**Deployment status:** Decommissioned after demonstration and load testing.
The source code, deployment configuration, and benchmark evidence (result
files and k6 and Grafana screenshots) remain available in this repository.  
**Benchmark highlight:** 1,464 req/s at 300 VUs, p95 240 ms, 0% HTTP failures (2 min 40 s run)
 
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
- [Why Lua Scripts?](#why-lua-scripts)
- [PostgreSQL and Flyway](#postgresql-and-flyway)
- [Kafka Audit Pipeline](#kafka-audit-pipeline)
- [Security](#security)
- [Observability](#observability)
- [REST API](#rest-api)
- [Local Development](#local-development)
- [Environment Configuration](#environment-configuration)
- [Running Tests](#running-tests)
- [Load Testing](#load-testing)
- [AWS Deployment](#aws-deployment)
- [CI/CD](#cicd)
- [AWS Benchmark Results](#aws-benchmark-results)
- [Local Validation](#local-validation)
- [Project Structure](#project-structure)
- [Engineering Decisions](#engineering-decisions)
- [Algorithm Trade-offs](#algorithm-trade-offs)
- [Limitations and Production Gaps](#limitations-and-production-gaps)
- [License](#license)

---

## What This Project Does

Rate limiting is a distributed-systems problem when multiple application instances need to enforce the same quota.

An instance-local counter such as a Java `HashMap` or `ConcurrentHashMap` works only inside one JVM. Once the application is horizontally scaled, different instances can make independent decisions for the same tenant. This also exposes a shared platform to the noisy-neighbour problem, where one tenant consumes a disproportionate share of backend capacity.

This platform moves the enforcement state to Redis and executes the rate-limit decision through Redis Lua scripts. The decision is therefore made against shared state and the critical read-modify-write operations are executed atomically by Redis.

PostgreSQL is intentionally kept out of the request enforcement hot path. It stores tenant configuration, quota tiers, overrides, API-key rotation history, audit records, and usage summaries. Redis stores the state required for real-time enforcement and also caches tenant configuration.

Kafka decouples audit-event publication from audit persistence so that PostgreSQL writes do not have to happen synchronously inside the request enforcement path.
 
---

## Architecture

### Request flow

```text
                      ┌──────────────────────┐
                      │     Client / k6      │
                      └──────────┬───────────┘
                                 │ HTTP :80
                                 ▼
                      ┌──────────────────────┐
                      │ Application Load     │
                      │ Balancer (public)    │
                      └──────────┬───────────┘
                                 │ HTTP :8080 (IP targets)
                                 ▼
┌──────────────────────────────────────────────────────────────┐
│      Spring Boot on ECS Fargate (2 tasks, private subnets)   │
│                                                              │
│  JWT Security → RateLimitFilter → Tenant Resolution          │
│                                │                             │
│                                ▼                             │
│     Tenant Config Cache (Redis HIT, or MISS → PostgreSQL)    │
│                                │                             │
│                                ▼                             │
│                        AlgorithmSelector                     │
│                                │                             │
│        Fixed Window │ Sliding Window │ Token │ Leaky Bucket  │
│                                │                             │
│                                ▼                             │
│                  Redis Lua Script (ElastiCache)              │
│                                │                             │
│                      ALLOW / DENY decision                   │
│                     ┌──────────┴──────────┐                  │
│                     ▼                     ▼                  │
│               HTTP response       Async audit event          │
└───────────────────────────────────────────┼──────────────────┘
                                            ▼
                                      Amazon MSK
                                            │
                                            ▼
                               Audit Consumer (+ DLT)
                                            │
                                            ▼
                                  RDS PostgreSQL
```

### AWS topology

```text
VPC 10.0.0.0/16 (3 public + 3 private subnets across 3 AZs)
 
Public subnets
  ├── Application Load Balancer (2 AZs)
  └── NAT Gateway (single)
 
Private subnets
  ├── ECS Fargate: rateguard-backend (2 tasks)
  ├── ECS Fargate: Prometheus :9090 ──scrapes──► app.rg.local
  ├── ECS Fargate: Grafana :3000 ─────queries──► prometheus.rg.local
  ├── RDS for PostgreSQL (Multi-AZ)
  ├── ElastiCache for Redis OSS (primary + replica)
  └── MSK (2 brokers, KRaft)
 
Supporting services: ECR · Cloud Map · CloudWatch · IAM · Secrets Manager · SSM
```

Only the load balancer is public. Backend tasks, data services, and monitoring have no public access.
 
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
- Provisioned Grafana dashboard
- CloudWatch infrastructure metrics and container logs

### Cloud and Operations

- Dockerized application
- Docker Compose local stack
- ECS Fargate deployment behind an Application Load Balancer
- ECS deployment circuit breaker with rollback
- Private container images in Amazon ECR
- Private service discovery through AWS Cloud Map
- IAM authentication and TLS for Kafka
- Secrets injected from AWS Secrets Manager
- GitHub Actions build and test pipeline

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

The following tiers are seeded by the database migrations.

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

Response headers: `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset`, `X-RateLimit-Algorithm`, and `Retry-After` on `429` responses.
 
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

Redis is used for both tenant configuration caching and runtime rate-limit state. Every application task connects to the same primary endpoint, so all instances observe the same counters and bucket state.

| Purpose | Key | Data type | Notes |
|---|---|---|---|
| Tenant config cache | `tenant:config:<api-key-hash>` | Serialized `TenantConfigCache` JSON | TTL 30 seconds |
| Fixed Window | `rl:fw:<tenant-id>:<endpoint>:<window-start>` | STRING | Counter per window |
| Sliding Window | `rl:sw:<tenant-id>:<endpoint>` | SORTED SET | Scores are request timestamps |
| Token Bucket | `rl:tb:<tenant-id>:<endpoint>` | HASH | Token state and last-refill timestamp |
| Leaky Bucket | `rl:lb:<tenant-id>:<endpoint>` | HASH | Queue state and last-leak timestamp |
 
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

The local stack runs PostgreSQL 15. The AWS deployment used Amazon RDS for PostgreSQL 16.16.
 
---

## Kafka Audit Pipeline

Rate-limit decisions can produce audit events without making PostgreSQL persistence part of the synchronous enforcement path.

```text
RateLimitFilter → AuditEventPublisher → Kafka topic: rate-limit-audit
                → AuditConsumer → PostgreSQL rate_limit_audit_log
```

Failed audit processing is routed to `rate-limit-audit-dlt`.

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

An event is intended to be persisted to PostgreSQL before it is acknowledged.

### Topics on Amazon MSK

| Topic | Partitions | Replication factor | Retention | Purpose |
|---|---:|---:|---|---|
| `rate-limit-audit` | 6 | 1 | 7 days | Allow/deny audit events |
| `rate-limit-audit-dlt` | 1 | 1 | 30 days | Failed audit events |

Topics were provisioned explicitly; auto-creation is disabled in the AWS profile. A replication factor of 1 was a deliberate demo choice, so topic data is **not** redundant across brokers.
 
---

## Security

### API-key authentication

Tenant requests use:

```http
X-Api-Key: <TENANT_API_KEY>
```

The application does not use the plaintext API key as the database lookup value. It hashes the supplied key with SHA-256 and resolves the tenant using the resulting hash.

### JWT authentication

Administrative APIs use stateless JWT authentication. The login endpoint is:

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

`/actuator/**` is permitted at the application level. Restrict it at the network or application layer before any non-demo use.

### Network security

| Component | Inbound access |
|---|---|
| Load balancer | Public HTTP 80 (a 443 rule exists, but no HTTPS listener is configured) |
| Backend tasks | 8080 from the load balancer and monitoring |
| RDS | 5432 from backend and temporary admin access |
| ElastiCache | 6379 from backend |
| MSK | 9098 from backend |
| Monitoring | 9090 internally; 3000 and 9090 through SSM port forwarding |

### AWS identity and secrets

- The ECS execution role handles image pulls, log delivery, and secret retrieval.
- A separate task role grants the application MSK access scoped to the project's cluster and topics.
- AWS Secrets Manager holds the database credential and application secrets.
- Administrative access used SSM Session Manager through a temporary private host with no public IP and no inbound SSH.

### Transport security

- Kafka traffic uses TLS with IAM SASL authentication.
- RDS and ElastiCache are encrypted at rest.
- The public endpoint is **HTTP only**, and Redis in-transit encryption is disabled. Do not send real credentials or sensitive data to this deployment.

### Credential handling

Credentials must not be committed to Git. Use environment variables locally and Secrets Manager on AWS for database credentials, the Grafana password, the JWT secret, and other secrets.
 
---

## Observability

### Prometheus

Prometheus scrapes `/actuator/prometheus` every **5 seconds**. On AWS it runs as a private Fargate service, discovers backend tasks through `app.rg.local` (refreshed every 10 seconds), uses a 4-second scrape timeout, and retains data for 2 days.

### Grafana

Grafana is provisioned with the project's Prometheus datasource and rate-limiter dashboard. On AWS it runs as a private Fargate service, accessed through SSM port forwarding.

The dashboard includes panels for:

- Request rate by algorithm
- Denial rate
- Soft-warned rate
- Redis/Lua latency percentiles
- Tenant configuration cache hit rate
- Redis failover events

### CloudWatch

| Source | Metrics reviewed or targeted |
|---|---|
| ECS / Container Insights | CPU, memory, task and container insights |
| Application Load Balancer | Request count, response time, healthy hosts, 5XX count |
| RDS | CPU, connections, free storage, read/write latency |
| ElastiCache | CPU, memory usage, connections, hits, misses, evictions |
| MSK | Broker traffic and health |

Container logs go to `/rateguard/backend`, `/rateguard/prometheus`, and `/rateguard/grafana`, each retained for 7 days.
 
---

## REST API

The API is versioned under `/api/v1`.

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
| `POST` | `/api/v1/tenants/{id}/reset` | Reset tenant |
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

Usage history supports `granularity`, `from`, `to`, `page`, and `size`.

### Audit

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/v1/audit` | Query paginated audit events |

Audit queries support `tenantId`, `decision`, `from`, `to`, `page`, and `size`.

### Health and metrics

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/actuator/health` | Health check (used by the load balancer) |
| `GET` | `/actuator/prometheus` | Prometheus metrics |

### Rate-limit test endpoint

This endpoint is intentionally available without JWT authentication so that rate-limit behavior can be tested directly with a tenant API key.

```bash
curl -i \
  -H "X-Api-Key: <TENANT_API_KEY>" \
  http://<ALB_DNS_NAME>/api/v1/test
```
 
---

## Local Development

### Prerequisites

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

```bash
cp env.example .env
```

On Windows PowerShell:

```powershell
Copy-Item env.example .env
```

Populate the required values in `.env`. The application reads:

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

This starts PostgreSQL, Redis, Zookeeper, Kafka, Prometheus, Grafana, and the Spring Boot application.

### Check containers and application health

```bash
docker compose ps
curl http://localhost:8080/actuator/health
```

Expected healthy status:

```json
{"status":"UP"}
```

### Local service endpoints

```text
Spring Boot: http://localhost:8080
Swagger UI:  http://localhost:8080/swagger-ui/index.html
Prometheus:  http://localhost:9090
Grafana:     http://localhost:3000
PostgreSQL:  localhost:5432
Redis:       localhost:6379
Kafka:       localhost:9092
Zookeeper:   localhost:2181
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

The repository includes `env.example`, which documents the environment-variable names without storing secrets.

For local development, the default Spring configuration also provides development defaults for the database, Redis, Kafka, and JWT settings. For any shared or production environment, explicitly configure the environment variables instead of relying on defaults.

On AWS, configuration is supplied through the ECS task definition, with secrets referenced from Secrets Manager. The AWS application profile configures Kafka with `SASL_SSL` and `AWS_MSK_IAM` using `aws-msk-iam-auth` 2.4.0.
 
---

## Running Tests

The project uses JUnit 5 and Testcontainers (PostgreSQL, Kafka, Redis, JUnit Jupiter).

```bash
./mvnw verify
```

On Windows:

```powershell
.\mvnw.cmd verify
```

### Test coverage in the repository

**Algorithm tests:** Fixed Window, Sliding Window, Token Bucket, Leaky Bucket, concurrent enforcement, tenant/endpoint isolation, Fixed Window boundary-burst behavior, and Sliding Window comparison.

**Security tests:** successful JWT login, invalid credentials, unknown user, missing JWT, valid admin JWT, expired JWT, authorization checks, protected registration, and rate-limited endpoint with API key authentication.

**End-to-end algorithm selection:** the test suite verifies that seeded tiers select the intended algorithm, and that tenants using different algorithms do not interfere with each other's enforcement state.

```text
FREE                → FIXED_WINDOW
STARTER             → SLIDING_WINDOW
GROWTH              → TOKEN_BUCKET
INTERNAL_DOWNSTREAM → LEAKY_BUCKET
```

**Redis failure behavior:** integration tests cover both configured failure strategies.

```text
OPEN   → requests are allowed through when Redis is unavailable
CLOSED → requests return service-unavailable behavior when Redis is unavailable
```

**Audit pipeline:** an integration test covers persistence of published audit events by the Kafka-to-PostgreSQL consumer.
 
---

## Load Testing

The repository contains `loadtest/enforcement.js`. The script randomly selects among four configured tenant API keys and sends requests to `/api/v1/test`. It accepts both `200` and `429` as valid rate-limiter outcomes and verifies that the `X-RateLimit-Algorithm` header is present.

It reads these environment variables:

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
 
---

## AWS Deployment

The application runs as containers on Amazon ECS with AWS Fargate in `ap-south-1`, using managed services for state and messaging.

### Complete AWS architecture

```text
                      Clients / API consumers / k6
                                   │ HTTP :80
                                   ▼
┌─ AWS ap-south-1 · VPC 10.0.0.0/16 ─────────────────────────────────────────┐
│                          Internet Gateway                                  │
│                                   │                                        │
│  PUBLIC SUBNETS                   ▼                                        │
│    ┌────────────────────────────────────┐        ┌─────────────┐           │
│    │     Application Load Balancer      │        │ NAT Gateway │──► outbound
│    └─────────────────┬──────────────────┘        └──────▲──────┘           │
│                      │ HTTP :8080                       │                  │
│  PRIVATE SUBNETS     ▼                                  │                  │
│    ┌─ ECS Fargate: rateguard-cluster ───────────────────┴───────────────┐  │
│    │   Backend Task 1 (Spring Boot)      Backend Task 2 (Spring Boot)   │  │
│    │        ▲                                                           │  │
│    │        │ scrape /actuator/prometheus (app.rg.local)                │  │
│    │   Prometheus :9090  ◄──── query (prometheus.rg.local) ──── Grafana │  │
│    │                                                            :3000   │  │
│    └──────┬───────────────────────┬──────────────────────┬──────────────┘  │
│           │ :5432                 │ :6379                │ :9098 IAM + TLS │
│           ▼                       ▼                      ▼                 │
│    RDS PostgreSQL          ElastiCache Redis        Amazon MSK             │
│    (Multi-AZ)              (primary + replica)      (2 brokers, KRaft)     │
│                                                                            │
│    Temporary SSM access host ── port forwarding ──► Grafana / Prometheus   │
└────────────────────────────────────────────────────────────────────────────┘
 
Regional services:
  ECR              → container images pulled by ECS
  Secrets Manager  → secrets injected at task startup
  IAM              → task execution role and application task role
  Cloud Map        → private DNS namespace rg.local
  CloudWatch       → AWS service metrics and container logs
```

### End-to-end AWS flow

**Request enforcement (synchronous)**

1. The client sends a request with `X-Api-Key` to the load balancer over HTTP.
2. The load balancer forwards it to a healthy backend task.
3. The task hashes the key and reads the tenant configuration from ElastiCache, falling back to RDS on a cache miss.
4. A Lua script on the Redis primary makes the atomic allow/deny decision, shared by both tasks.
5. The task returns the response with rate-limit headers, or `429` when a hard limit is exceeded.

**Audit pipeline (asynchronous)**

```text
Backend task → MSK (rate-limit-audit) → Audit consumer → RDS PostgreSQL
                                              │ on repeated failure
                                              ▼
                                     rate-limit-audit-dlt
```

The audit consumer runs inside the backend application.

**Monitoring**

```text
Backend tasks ◄── scrape ── Prometheus ◄── query ── Grafana ◄── SSM port forwarding ── Admin
AWS services and container logs ──► CloudWatch
```

**Image delivery**

```text
Source → Docker build → ECR push → Task definition revision → ECS service deployment
```

### Services and responsibilities

| AWS service | Responsibility |
|---|---|
| Application Load Balancer | Public entry point and health-checked traffic distribution |
| ECS Fargate | Runs backend, Prometheus, and Grafana without managing servers |
| ECR | Private images for backend, Prometheus, and Grafana |
| RDS for PostgreSQL | Durable configuration, audit, and usage data |
| ElastiCache for Redis OSS | Shared rate-limit state and tenant cache |
| MSK | Asynchronous audit event stream |
| Cloud Map | Private DNS discovery (`rg.local`) |
| CloudWatch | Infrastructure metrics and container logs |
| IAM + Secrets Manager | Workload permissions and secret injection |
| Systems Manager | Private administrative access |

### Compute

| Setting | Backend | Prometheus / Grafana |
|---|---|---|
| CPU / memory per task | 1 vCPU / 2 GiB | 0.25 vCPU / 512 MiB each |
| Desired tasks | 2 | Separate ECS services |
| Networking | Private subnets, no public IP | Private subnets |

The backend tasks span two Availability Zones. Deployment circuit breaker with rollback and AZ rebalancing are enabled. Autoscaling is not configured.

### Load balancer

| Setting | Value |
|---|---|
| Listener | HTTP :80 |
| Target group | HTTP :8080, IP targets |
| Health check | `/actuator/health`, expects `200` |

### Data services

| Service | Configuration |
|---|---|
| RDS | PostgreSQL 16.16, `db.m7g.large`, 100 GiB gp3, Multi-AZ, encrypted, private, 1-day backups, deletion protection off |
| ElastiCache | `cache.t4g.small`, 1 shard, primary + replica, Multi-AZ automatic failover, encrypted at rest, TLS off |
| MSK | Kafka 3.9.x (KRaft), 2 × `kafka.m7g.large`, 100 GiB per broker, IAM auth on port 9098, TLS, private |

### Networking

A dedicated VPC (`10.0.0.0/16`) has three public and three private subnets. Private resources reach the internet through a single NAT Gateway, which is a single-AZ dependency accepted for the demo.

### Service discovery

| DNS name | Used by |
|---|---|
| `app.rg.local` | Prometheus, to scrape backend tasks |
| `prometheus.rg.local` | Grafana datasource |

### Deployment workflow

Resources were provisioned manually with the AWS CLI and console (no Terraform or CloudFormation).

1. Build the application and run tests locally.
2. Build the backend, Prometheus, and Grafana Docker images.
3. Authenticate to ECR and push the image tags.
4. Register or update ECS task definitions (image, CPU/memory, environment, secrets, IAM roles, `awslogs`).
5. Deploy ECS services into private subnets with security groups and Cloud Map registration.
6. Route public traffic through the load balancer target group.
7. Validate Flyway migrations, database connectivity, Redis enforcement, MSK publishing, and API responses.
8. Open Grafana and Prometheus through SSM port forwarding.
9. Run k6 and inspect CloudWatch and Grafana for the same time window.

Pushing a new image to ECR does not update running tasks. A new task definition revision must reference it and be deployed.

### Deployment validation

- `/actuator/health` returned `200` and the OpenAPI documentation was accessible.
- The audit API returned both allowed and denied decisions for a tenant.
- Requests were observed reaching both backend tasks, with quota state shared between them.

### Teardown

1. Stop load generation and export metrics, logs, and other evidence.
2. Scale down or delete ECS services and remove temporary SSM access resources.
3. Delete the load balancer, target group, and Cloud Map registrations.
4. Delete MSK, ElastiCache, and RDS once their data is no longer needed.
5. Remove the NAT Gateway, release its Elastic IP, then remove network resources.
6. Remove ECR images, log groups, IAM roles and policies, and secrets.

The demonstration environment was decommissioned after testing.
Resource deletion was verified using AWS CLI. Local source code,
deployment configurations, and benchmark evidence were retained.
 
---

## CI/CD

GitHub Actions is configured in `.github/workflows/ci.yml`. For pushes and pull requests targeting `main`, the pipeline:

1. Checks out the repository.
2. Sets up Java 21 using Temurin.
3. Starts PostgreSQL as a GitHub Actions service.
4. Runs `./mvnw -B verify`.
5. Builds the Docker image.
6. Uploads Maven test reports.

AWS deployment is currently a manual step (see [Deployment workflow](#deployment-workflow)).
 
---

## AWS Benchmark Results

k6 ran from a Fedora workstation against the public load balancer endpoint. Each run had 20 seconds of ramp-up, 2 minutes of steady state, and 20 seconds of ramp-down.

| Metric | 100 VUs | 150 VUs | 300 VUs |
|---|---:|---:|---:|
| Total requests | 75,661 | 113,918 | 234,514 |
| Throughput | 472.65 req/s | 711.67 req/s | 1,464.33 req/s |
| Average latency | 184.62 ms | 183.87 ms | 178.87 ms |
| p50 latency | 203.24 ms | 201.98 ms | 200.19 ms |
| p90 latency | 209.19 ms | 212.46 ms | 216.58 ms |
| p95 latency | 211.46 ms | 217.21 ms | 240.22 ms |
| p99 latency | 240.84 ms | 385.76 ms | 319.52 ms |
| Max latency | 629.26 ms | 433.32 ms | 641.39 ms |
| HTTP request failures | 0% | 0% | 0% |
| Checks passed | 100% | 100% | 100% |

Across all three runs, **424,093 requests** completed and **848,186 checks** passed.

### Reading the results

- Throughput rose roughly in proportion to concurrency; 300 VUs delivered about 2.06× the throughput of 150 VUs.
- Average latency stayed near 179–185 ms.
- Tail latency did not increase monotonically: p99 at 150 VUs was higher than at 300 VUs.
- Latency is end-to-end as seen by k6, including the network path to `ap-south-1`. It is not Redis/Lua execution time.
- `200` and `429` both count as success, so throughput includes rejected requests, and 0% failures means no unexpected HTTP or transport errors.

These are short closed-loop tests from one load generator. They are not a capacity ceiling, an endurance test, or a production SLA.
 
---

## Local Validation

A separate load test was run against the Dockerized local deployment:

| Load | Duration | Requests | Throughput | HTTP p50 | HTTP p95 | HTTP p99 | HTTP Errors |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 100 VUs | 60 s | 562,909 | ~9,380 req/s | 9.93 ms | 16.91 ms | 22.01 ms | 0% |

This validates the behavior and performance of the local development stack. It is separate from the AWS results and should not be interpreted as a cloud capacity guarantee.
 
---

## Project Structure

```text
distributed-rate-limiter/
├── .github/workflows/ci.yml
├── grafana/provisioning/
│   ├── dashboards/
│   │   ├── dashboard-provider.yml
│   │   └── rate-limiter-dashboard.json
│   └── datasources/prometheus.yml
├── loadtest/enforcement.js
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
│   │   │   ├── config/
│   │   │   │   ├── AsyncConfig.java
│   │   │   │   ├── KafkaConfig.java
│   │   │   │   ├── OpenApiConfig.java
│   │   │   │   ├── PasswordConfig.java
│   │   │   │   ├── RedisConfig.java
│   │   │   │   └── SecurityConfig.java
│   │   │   ├── controller/
│   │   │   │   ├── AuditController.java
│   │   │   │   ├── AuthController.java
│   │   │   │   ├── QuotaTierController.java
│   │   │   │   ├── TenantController.java
│   │   │   │   ├── TestingController.java
│   │   │   │   └── UsageController.java
│   │   │   ├── domain/
│   │   │   │   ├── entity/
│   │   │   │   └── enums/
│   │   │   ├── dto/
│   │   │   │   ├── internal/
│   │   │   │   ├── request/
│   │   │   │   └── response/
│   │   │   ├── exception/
│   │   │   ├── filter/
│   │   │   ├── repository/
│   │   │   └── service/audit/
│   │   └── resources/
│   │       ├── application.yml
│   │       ├── application-docker.yml
│   │       ├── db/migration/
│   │       └── lua/
│   │           ├── fixed_window.lua
│   │           ├── sliding_window.lua
│   │           ├── token_bucket.lua
│   │           └── leaky_bucket.lua
│   └── test/java/com/ratelimiter/
│       ├── algorithm/
│       ├── controller/
│       ├── filter/
│       └── service/
├── Dockerfile
├── docker-compose.yml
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

Tenant configuration and persistent audit information belong in PostgreSQL, while runtime enforcement state belongs in Redis. Caching tenant configuration avoids a PostgreSQL lookup on repeated requests.

### Kafka for asynchronous auditing

Audit persistence is intentionally separated from request enforcement. Kafka provides the asynchronous boundary between decision generation and PostgreSQL persistence.

### Flyway for schema evolution

Database changes are versioned and applied through migrations rather than allowing Hibernate to manage production schema changes.

### Testcontainers

Integration tests use real Redis, PostgreSQL, and Kafka containers rather than relying only on mocks. This allows concurrency, persistence, and messaging behavior to be tested against the actual infrastructure components.

### Virtual threads

The application enables Java virtual threads through Spring Boot configuration, allowing request handling to use Java 21's lightweight concurrency model.

### ECS Fargate for compute

Fargate runs the containers without servers to patch or size. Running two backend tasks exercises the core design claim: separate instances enforce one shared quota.

### Managed data services

RDS, ElastiCache, and MSK move database, cache, and broker operations to AWS, and keep all state outside the application tasks so tasks can be replaced freely.

### Private by default

Only the load balancer is internet-facing. Service discovery replaces hard-coded task IPs, and monitoring is reached through SSM instead of public ingress.
 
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

## Limitations and Production Gaps

The AWS environment was built as a demonstration. The following would need to change for production.

| Area | Demo setting | Production consideration |
|---|---|---|
| Public transport | HTTP only | ACM certificate, HTTPS listener, HTTP redirect |
| Redis transport | TLS disabled | Enable TLS and update the client configuration |
| Login protection | No rate limit on the login endpoint documented | AWS WAF rate rule or application-level limit |
| Actuator exposure | Permitted by the application | Block `/actuator/prometheus` from public traffic |
| Kafka durability | 2 brokers, RF=1 | Higher replication factor, min ISR, broker-failure tests |
| NAT | Single gateway | Multi-AZ NAT or VPC endpoints |
| Scaling | 2 fixed tasks | ECS Service Auto Scaling, tested under load |
| Benchmarking | 2 min 40 s per level | Soak tests and repeated runs |
| Recovery | 1-day backups, no deletion protection | Defined recovery objectives and restore tests |
| Observability | Short retention | Alerting and durable retention |
| Secrets | No rotation cadence defined | Rotation with application testing |
| Infrastructure | Manual provisioning | Terraform, CloudFormation, or CDK |

The benchmarks do not establish autoscaling, failover recovery, broker-failure tolerance, long-term stability, or production readiness.
 
---

## License

This project is maintained as a portfolio/backend engineering project.
 
