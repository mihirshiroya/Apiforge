# APIForge

APIForge includes a Spring control plane, gateway, usage worker and React developer portal. Start with the local setup below. See [deployment and recovery](deploy/runbook.md) and [release checks](deploy/monitoring/RESULTS.md) before deploying.

## Local development

Use Linux or macOS with Bash, curl, Docker Compose v2, JDK 25, Maven 3.9.11 and Node.js 24 with npm. Run from the checkout root.

```sh
./dev
```

Wait for the ready message, then open the portal on 127.0.0.1 port 5173. Visit /status to inspect the control plane (8080), gateway (8081) and worker (8082). Edit web/src for hot reload. Restart the script to rebuild Java changes.

Ctrl+C stops the host processes. Run `docker compose down` to remove the local containers. Treat all local data as disposable. The Compose stack uses development credentials and loopback bindings only. Never expose it publicly.

| Dependency | Host port |
| --- | --- |
| PostgreSQL | 5432 |
| Redis | 6379 |
| Kafka in KRaft mode | 9092 |
| ClickHouse HTTP | 8123 |
| Keycloak in development mode | 8180 |
| Mock upstream (static nginx welcome response) | 8090 |

## Verification

`./dev --check` runs the same workflow as CI, including the production frontend build, route tests, formatting checks, Maven verification, a Flyway migration test using a temporary PostgreSQL container, and smoke checks against all services. It exits after verification, leaving Compose dependencies available.

For individual checks use `mvn -f backend/pom.xml verify spotless:check` or run `npm ci && npm test && npm run build` inside web. Format with `mvn -f backend/pom.xml spotless:apply` and `npx prettier --write src index.html tsconfig.json vite.config.ts` from their respective directories.

## Identity and workspaces

Open /workspace on the loopback portal using 127.0.0.1 (the registered OIDC redirect host). Choose Sign in, then Register. Mailpit on port 8025 captures verification, password reset and invitation messages locally. Use separate browser profiles for separate accounts. Owners can invite a verified address and change other members' roles. Invitation links expire after 48 hours. Reissuing an invitation invalidates the old link.

The control plane checks issuer and audience and uses a verified email for invitation acceptance. Workspace authorization comes from PostgreSQL membership. The application connects as forge_app with row security, while Flyway uses a separate schema owner. The identity migration creates a development role and password on a dedicated local PostgreSQL cluster. Do not use these credentials or the development realm outside local testing.

## Registry

Select a workspace as its owner or a publisher. Register a unique slug and upload a self-contained OpenAPI 3 YAML or JSON document with at least one operation. Each positive major version starts as a draft. Publish, deprecate and retire are sequential transitions. The version change, audit entry and configuration outbox event share one transaction. Signed-in users can retrieve the management OpenAPI schema from the control plane at /v3/api-docs.

## Local gateway

The control plane writes an outbox record with each version transition. The local launcher enables the relay with FORGE_RELAY=true. It publishes Redis snapshots and Kafka configuration changes. Gateways keep their last routes during temporary Redis failures and also poll snapshots every three seconds. Check deployment in the workspace to see recently reported gateway IDs and revision numbers.

Route hosts use the workspace UUID followed by .localhost. Call port 8081 with the path /{slug}/v{major}/{operation}. For offline routing checks, ./dev enables a local fixture for the reserved hostname in https://mock.apiforge.test which echoes the stripped path without opening a network connection. Use GET /pets/{id} to check path variables. Real upstream connections require a public IPv4 destination. Redirects are not followed.

## Subscriptions

Create a plan on a published API. Public APIs with plans appear on the workspace's public catalog link. Members create their own developer apps, choose plans and request subscriptions. Plans can require publisher approval. Suspension and cancellation revoke the subscription's keys.

Supply a secret FORGE_PEPPER of at least 32 characters to the control plane and gateway. For local development ./dev generates an ignored .local-pepper file on first use. Keep it private. Copy the one-time key and use the X-API-Key header. Test keys only work with the local mock hostname. Scopes are comma-separated HTTP methods. Rotation issues a 30-day key and shortens the old key's lifetime to at most five minutes. Redis holds the active authorization records. Losing this data requires reissuing affected keys.

## Distributed limits

Configure requests per second, burst size and a monthly UTC quota when creating a plan. Hard limits return 429 and Retry-After. Soft quota plans keep counting beyond the quota. Redis evaluates the bucket and quota atomically on one cluster slot. The gateway attempts to refund 5xx responses. During Redis failure only recently cached credentials can work for up to four seconds with a conservative local limit. This fallback does not reconstruct lost quota history.

For the two-instance check, run ./dev, then in a separate terminal export FORGE_PEPPER from the same secret and launch the gateway JAR with FORGE_DEMO=true and --server.port=8083. Run `BURST_TEST=1 bash tests/routes.sh` from the repository root with k6 on PATH, the same pepper exported and both gateways healthy. This exercises revocation and two separate 200-request bursts against a shared quota and a shared token bucket.

## Gateway protections

A version can set a timeout, concurrency cap, body size limit, one allowed browser origin and exact allowed or blocked client IPs. The gateway uses the socket peer address. The shared tenant ceiling is 5,000 requests per second. Per-version circuits open at 50% failures after at least four calls and allow a recovery probe after 15 seconds.

Provide FORGE_SIGNING_KEY to each gateway and its upstream verifier. The dev launcher otherwise generates a per-run secret. The X-Forge-Signature header is a hexadecimal HMAC-SHA256 over newline-separated version UUID, method, rewritten raw path with query, X-Forge-Time, X-Request-ID and hexadecimal SHA-256 of the body. Upstreams must verify the signature, freshness and replay protection before serving requests. Direct deployments without a signing secret refuse real upstream calls.

## Request pipeline

The gateway writes route templates, IDs, method, outcome, timing and declared content lengths to a bounded queue. It never queues request bodies, raw URLs, credentials or headers. A separate producer sends to api.request.v1. Long outages, a full buffer or an abrupt shutdown may lose unacknowledged events. The worker batches inserts, retries storage failures and routes malformed records to api.request.v1.dlq. ClickHouse retains 90 days. Use FINAL when reading request_events for duplicate suppression.

Owners, publishers and analysts can search the most recent 100 matching requests from a workspace. The development stack uses loopback ClickHouse HTTP. Supply a private URL and credentials in other deployments.

## Analytics

The worker populates minute and hour materialized views. The dashboard refreshes every 15 seconds and shows UTC traffic, server errors and p95 latency. Developers see only subscriptions owned by their account. CSV exports follow the same access rules. Counts use distinct event IDs. Approximate latency percentiles can include replayed samples.

Run `bash tests/analytics.sh` after the stack has initialized. The benchmark creates a disposable ClickHouse container and checks the 30-day report against 100,000 generated records.

## Metering and test payments

Plan IDs identify immutable USD price versions. Create a new plan to change pricing. Included plans apply the monthly fee plus the additional rate above the threshold. Tiered plans use the unit price through the threshold and the additional rate thereafter. The hourly job runs at minute 5 UTC when the relay is enabled. It replaces closed-hour counts from distinct ClickHouse events and issues one immutable invoice per subscription/month after a six-hour grace period. Late usage within retention carries forward. Credits are separate owner adjustments.

The local launcher enables a signed test adapter with an ephemeral FORGE_PAYMENT_KEY. Test payments only settle simulated balances. No external provider is configured. The sender and verifier share a process.

## Developer tools and notifications

Open a workspace catalog to inspect operations, download the original specification and send a request through the local portal. Keys entered into the console stay in memory. After reviewing a downloaded specification, run `deploy/sdk tests/demo.yaml /tmp/pets-sdk` with a new destination to generate the TypeScript fetch SDK. The generator uses an isolated container without network access. The registry compares removed operations with the preceding major version. It does not detect every incompatible schema change.

The relay enables email notices at 50%, 80% and 100% of each subscription's monthly quota and when a version is deprecated. A version's sunset is 90 days after deprecation. Configure an administrator-approved HTTPS endpoint and a random secret of at least 32 characters under forge.hooks.<workspace UUID>.url and .secret. Verify X-Forge-Signature using HMAC-SHA256 over the raw delivery body and deduplicate using its first line. Delivery retries use exponential backoff with a maximum of six attempts. Owners can inspect delivery history.

## Operations and security review

The services expose /actuator/prometheus, liveness and readiness. Keep these paths private at the ingress. The monitoring folder contains a scrape configuration and Grafana dashboard. Set FORGE_LOG_FORMAT=ecs for structured logs. Configure the OpenTelemetry exporter for your collector before enabling external export. The platform-admin OAuth scope must only be assigned by a trusted identity administrator. It grants tenant ID listing and adjustment of gateway request ceilings, including zero for suspension. Redis loss can reset ceilings.

Rotate key peppers by configuring FORGE_PREVIOUS_PEPPER on gateways during the transition, setting the new FORGE_PEPPER everywhere, rotating all outstanding keys, and removing the old pepper after the overlap. Neither value belongs in source control.

Run deploy/monitoring/check-security with local image names after building. Use SOAK_TEST=1 DURATION=30m RATE=2000 bash tests/routes.sh against a local demo stack with k6 installed and the same FORGE_PEPPER exported. The load generator and gateway share resources when run together. The test reports end-to-end latency and includes client overhead.

## Launch features

The first Step 14 release covers two opt-in gateway features. Both are off by default.

- Enable FORGE_JWT_ENABLED=true with FORGE_JWT_ISSUER and FORGE_JWT_PUBLIC_KEY (base64 DER SubjectPublicKeyInfo, RSA 2048 bits or larger). Trust only an issuer that independently authorizes each grant. Use RS256 with audience apiforge-gateway, expiration, tenant_id and key_id claims. The key ID must identify an active live grant for the tenant and version. Its method restrictions, revocation and quotas still apply. Select JWT in the console and enter only the token. Send exactly one credential.
- Enable FORGE_CANARY_ENABLED=true on every gateway replica. In Gateway policy enter an HTTPS origin without a trailing slash and an integer traffic percentage. Selection is random per request. Both upstreams share version limits and circuit state. The mock host stays local. Set the percentage to zero for immediate rollback on configuration refresh.

### Local demo

Run ./dev and register with a verified email. In Workspace choose Create demo workspace. This creates a private tenant-owned Pet directory API, imports tests/demo.yaml and publishes a sandbox plan. Register an app, subscribe, issue a test GET key and try pet ID 7. Use the returned request ID in Logs. Exceed four rapid requests to see 429. After the bucket refills, request pet ID fault repeatedly to simulate upstream failures. Check for 503 on a normal request while the circuit is open. The fixture exists only with FORGE_DEMO=true. Inspect metering after rollup, then use another account in another workspace to verify separation.

The CI suite covers tenant separation, replay-safe metering, invoicing and the local gateway fault sequence in separate tests. The follow-up releases add caching, declarative policies and OpenAPI sandbox examples. The advanced releases add AI token pricing, tenant SSO and per-key traffic investigations. See [feature flags and examples](FEATURES.md#advanced-releases-after-step-18).

See the [feature checklist and research](FEATURES.md) for the next gateway and portal workflows.

The [advanced gateway checklist](FEATURES.md#advanced-gateway-checklist) covers operator flags, publisher settings and clients. For the full local suite, install Python dependencies with `python3 -m pip install playwright==1.56.0 websockets==16.0 grpcio==1.76.0` and run `FORGE_BROKER_DEMO=1 FORGE_JOURNEY=1 ./dev --check` with Chrome or Chromium available. Protocol tests use Redis database 14 and a separate loopback-only test gateway. The production jar excludes the test transport.
