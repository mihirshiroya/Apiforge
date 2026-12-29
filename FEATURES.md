# APIForge feature checklist

The first launch added JWT and weighted routing. This increment follows the next gateway priorities in the PRD, with a portable developer workflow to exercise them.

## Research and decisions

- [HTTP caching, RFC 9111 sections 3–5](https://github.com/httpwg/http-core/blob/main/rfc9111.xml) requires respecting explicit storage restrictions, authorization and freshness. Accept only a narrow subset of public JSON responses. Run authentication and quotas on every hit.
- [Kong decK diff](https://github.com/Kong/deck/blob/main/cmd/gateway_diff.go) compares desired and current configuration before sync. Give publishers a reviewable policy document with an optimistic revision check.
- [OpenAPI 3.0.3 Media Type Object](https://github.com/OAI/OpenAPI-Specification/blob/main/versions/3.0.3.md#media-type-object) describes inline examples and named examples. Use them to exercise success and error handling without contacting a real provider.
- [Postman's collection SDK fixture](https://github.com/postmanlabs/postman-collection/blob/develop/examples/nested-v2-collection.json) groups named requests in one file. Generate requests from the same operation list as the console and keep credentials out of exports.

## Delivery

- [x] 15. Per-version GET caching, bounded freshness, bypass, invalidation and hit diagnostics.
- [x] 16. Declarative gateway policies with JSON export, validation, change preview and guarded apply.
- [x] 17. Sandbox responses from OpenAPI examples, scenario selection and error simulation.
- [x] 18. Portable Postman collections, reusable URL parameters and interactive query parameters.

## Response caching

Set FORGE_CACHE_ENABLED=true on gateways (enabled in ./dev). In Gateway policy set a TTL of 1–300 seconds. Zero disables caching. Use only on read-heavy routes that tolerate stale reads across replicas. Each node has a 16 MiB weighted budget. A write invalidates its local version entries. Saving a policy changes the revision across replicas on refresh.

Only 200 JSON GET responses of known length up to 64 KiB with **Cache-Control: public, max-age=N** are eligible. The effective lifetime is capped by the remaining upstream freshness. Requests with cookies, conditionals, range or cache directives bypass storage and lookup. Canary and deprecated versions skip caching. Hits are scoped to the tenant, version, revision, key, URL and request header variant. Hits consume quota and count as billable successes. Inspect X-Forge-Cache or the console for HIT, MISS or BYPASS. MISS includes responses that were ultimately ineligible for storage.

## Policy documents

Enable FORGE_CONFIG_ENABLED=true in the control plane (included in ./dev). Open an active API version, expand Import or export policy and load the current configuration. Download JSON for version control, edit the policy fields and preview before applying. The version identifier and revision prevent applying a document to the wrong resource or overwriting a newer configuration.

For automation, use the control-plane bearer token with GET /api/v1/tenants/{tenant}/versions/{version}/configuration. POST the edited document to the same path with /preview appended. PUT to the original path to apply it. Both return the field changes. A stale revision returns 409. No-op applies skip audit and deployment. The document covers one gateway policy, excluding credentials, plans and the API specification.

## Sandbox examples

With FORGE_DEMO=true on the local gateway, import a new version with upstream https://mock.apiforge.test. Use only synthetic data. For application/json the importer reads inline named examples, a media example or a schema example. It ignores external references. Each operation can have 32 examples of up to 64 KiB each, with a 262,144 character budget for the serialized examples per version. Existing versions keep their original echo behavior until a new version is imported.

Select a scenario in Documentation and console or set X-Forge-Example to a status and name such as 404.missing. Automatic mode chooses the first success in lexical order, then falls back to path echo if none exists. Explicit scenarios bypass caching. The local fixture reserves /pets/fault for circuit tests.

Run FORGE_JOURNEY=1 ./dev --check with Python Playwright and Chromium or Google Chrome installed. This creates a disposable local account and workspace, verifies its email with Mailpit, previews and deploys a policy, subscribes, issues a test key and checks JSON, a cache hit with a new request ID and a 404 example. Use a disposable Compose environment since the account and demo records persist.

## Request collections

Open Documentation and console in the workspace catalog. Add up to 20 query parameters. Duplicate names, empty values and ordering are preserved. Values are URL-encoded and cleared after sending. Keep secrets out of URLs.

Export Postman collection downloads a v2.1 JSON file for the gateway-compatible operations with simple path parameters. It includes automatic and named sandbox requests. Import it into Postman, review baseUrl, set apiKey privately and fill in path variables such as path_id. Supply any request body and query parameters in Postman. Credentials, example bodies and typed inputs are excluded. The browser journey downloads the file and exercises an exported error scenario against the gateway.

## Advanced releases after Step 18

The PRD ends numbered steps at 14. These three releases continue its priority order after the cache, configuration and sandbox work. WebSocket, gRPC and filter plugins remain separate future releases.

- [x] 19. ADV-05 AI gateway usage, per-key request evidence, token reporting and token-rated invoices.
- [x] 20. IAM-06 Tenant SSO through Keycloak identity brokering, owner setup and workspace sign-in enforcement.
- [x] 21. ANA-07 Per-key traffic anomaly detection with a historical baseline and scoped investigation.

### Research

- OpenAI's [chat usage](https://github.com/openai/openai-python/blob/main/src/openai/types/completion_usage.py) and [Responses usage](https://github.com/openai/openai-python/blob/main/src/openai/types/responses/response_usage.py) use different input and output names. Normalize the two top-level counters. Nested cached and reasoning counts are subsets.
- [Keycloak JS](https://github.com/keycloak/keycloak-js/blob/main/lib/keycloak.js) sends an identity provider hint. [Keycloak's broker](https://github.com/keycloak/keycloak/blob/main/services/src/main/java/org/keycloak/services/resources/IdentityBrokerService.java) records the provider alias in the session. A hint guides sign-in. Enforce policy with a trusted claim in the verified access token.
- [Prometheus range functions](https://github.com/prometheus/prometheus/blob/main/docs/querying/functions.md) describe population standard deviation over a time interval. Use comparable windows including zeroes, an absolute floor and a relative threshold to keep low-volume noise out of the investigation list.

## 19. AI usage and pricing

Set FORGE_AI_ENABLED=true on the control plane and gateway. Enable Meter AI response tokens in Gateway policy. Route an OpenAI-compatible API through a provider adapter, or supply FORGE_AI_VERSION (one API version UUID), FORGE_AI_ENDPOINT (exact final HTTPS URL) and FORGE_AI_TOKEN from gateway secrets. The gateway injects the bearer token only on a matching POST after routing. Keep provider credentials out of specifications and policy documents. Deploy the updated ingestion worker before enabling metering.

The gateway inspects uncompressed, non-streaming successful JSON bodies up to 1 MiB in memory. Only counts and status enter telemetry. Missing, inconsistent, streaming and oversized usage is unavailable, never estimated. Cache hits record zero provider usage. Request quotas still apply. Review the last 30 days in AI token usage and inspect individual request IDs in Logs.

For a TOKENS plan set unit to USD per thousand input tokens and additional to USD per thousand output tokens. The monthly total rounds once to cents. The ledger retains request counts and both token counts. A token plan prevents switching off the version policy. Keep the global feature flag enabled while selling token plans. Trust the provider's counts only on verified upstreams and reconcile unavailable usage before relying on invoices. Local examples use synthetic counts.

## 20. Tenant single sign-on

Configure an enterprise OIDC or SAML identity provider in Keycloak. Map the server-owned identity_provider user session note to the string claim forge_idp on portal access tokens. Do not map editable profile attributes. Keep issuer, signature, audience and verified email checks enabled. Set FORGE_SSO_PROVIDERS on the control plane to an allowlist of comma-separated public aliases without spaces. An empty list disables new enrollment. Keep active providers available until all workspaces remove enforcement.

Sign in with the provider as an existing workspace owner. Ensure a second owner has tested their linked account. In Workspace single sign-on, require the current provider. Membership and application roles still apply. A different sign-in can see the workspace name and provider needed to sign in, but cannot read workspace data or accept its invitations. Existing gateway keys remain valid. An owner using the required provider can remove the requirement. Changes appear in the audit log.

FORGE_BROKER_DEMO=1 FORGE_JOURNEY=1 ./dev --check starts a separate loopback Keycloak with two disposable realms on port 8280. The files under deploy/sso contain public test identities and test-only credentials. Never import them into a shared identity service. The test uses OIDC and verifies provider sign-in, enforcement and removal. Production IdP configuration and SAML interoperability require separate validation.

## 21. Key traffic investigation

Set FORGE_ANOMALIES_ENABLED=true on the control plane (enabled in ./dev). Owners, publishers and analysts can open Unusual key traffic. The on-demand check compares each key's latest five minutes with the twelve preceding five-minute windows. Idle windows are zero. The defaults require at least 50 requests, at least triple the average, and more than three population standard deviations above that average. New keys without history use the minimum alone. Adjust the minimum from 5 to 1,000,000 and the multiplier from 2 to 20 per check.

GET /api/v1/tenants/{tenant}/analytics/anomalies?minimum=50&factor=3 returns up to 50 flagged key IDs, counts including 429s and server errors, baseline statistics and the window end time. Inspect requests uses that same end time and key to show up to 100 recent records. Delayed events can change results. Investigate before taking action. Detection never suspends keys or changes quotas.

## Advanced gateway checklist

These release numbers continue the PRD's GW-09 and ADV-06 requirements. Each capability needs an operator switch, publisher controls, deployment through existing version policies and a live gateway test.

- [x] 22. Proxy authenticated WebSocket upgrades and incremental SSE with bounded lifetimes and resume headers.
- [x] 23. Route native gRPC over HTTP/2, preserve binary messages, metadata and final RPC status.
- [x] 24. Load trusted custom gateway filters, validate ordered selections and enforce them before forwarding.

### Research

- Spring Cloud Gateway's [WebsocketRoutingFilter](https://github.com/spring-cloud/spring-cloud-gateway/blob/main/spring-cloud-gateway-server-webflux/src/main/java/org/springframework/cloud/gateway/filter/WebsocketRoutingFilter.java) upgrades HTTP routes and relays frames. Its [NettyWriteResponseFilter](https://github.com/spring-cloud/spring-cloud-gateway/blob/main/spring-cloud-gateway-server-webflux/src/main/java/org/springframework/cloud/gateway/filter/NettyWriteResponseFilter.java) flushes streaming responses. Preserve these paths and bypass response caching.
- The [gRPC HTTP/2 protocol](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md) specifies canonical POST paths, length-prefixed messages and status in trailers, including responses with only headers. Preserve the method path and carry API version selection separately.
- Spring's [GlobalFilter contract](https://github.com/spring-cloud/spring-cloud-gateway/blob/main/spring-cloud-gateway-server-webflux/src/main/java/org/springframework/cloud/gateway/filter/GlobalFilter.java) supports ordered reactive interception. Separate installation of trusted code by operators from selection of approved filters by publishers.

### 22. WebSocket and SSE

Set FORGE_STREAMS_ENABLED=true on the gateway and control plane (included in ./dev). Publish a GET operation with the normal HTTP or HTTPS upstream. Set streamSeconds in Gateway policy to 1–86400 seconds. Zero disables upgrades and event streams. A connection takes one quota unit and holds a concurrency slot until disconnect or expiry. Stream requests bypass caching, retries and JSON usage parsing.

Use a live key in X-API-Key. The console provides a WebSocket client example and a stoppable SSE reader with Last-Event-ID support. Use a WebSocket client with custom header support. Keep keys out of URLs. Use TLS in production and configure the ingress to forward WebSocket upgrades, disable buffering and allow the desired connection lifetime. Use the gateway endpoint directly for WebSockets.

For a local SSE route, run `curl -N -H "Host: $TENANT.localhost" -H "X-API-Key: $KEY" -H "Accept: text/event-stream" http://127.0.0.1:8081/feed/v1/events`. Reconnect with the last received ID if the provider supports replay.

### 23. Native gRPC

Enable FORGE_GRPC_ENABLED=true on both services (included in ./dev). The gateway accepts HTTP/2 with prior knowledge on the local plaintext listener. Terminate public TLS at an HTTP/2-capable ingress and preserve authority, trailers, streaming and cancellation to the gateway. Use HTTPS upstreams for TLS with ALPN. HTTP selects h2c for trusted test environments.

Register each method as a POST operation in OpenAPI, for example /demo.Echo/Unary. Enable Native gRPC in Gateway policy and subscribe with POST access. Use a live key. The client's authority selects the tenant. The x-forge-api metadata value selects the API slug and major version. The upstream receives the method path, custom metadata and gateway signature. The selector, cookies and client credentials are stripped.

```sh
grpcurl -plaintext -authority "$TENANT.localhost" -H "x-api-key: $KEY" \
  -H "x-forge-api: rpc/v1" -proto service.proto -d '{}' 127.0.0.1:8081 demo.Echo/Unary
```

Provide your own schema and payload. Unary, client streaming, server streaming and bidirectional calls share the policy timeout and total request byte limit including message framing. Calls consume one request each. HTTP metering records the transport status. Clients receive RPC status and messages through gRPC metadata. Streaming signatures use the literal STREAMING in place of a body digest. They authenticate the signed request fields only, so use TLS to protect message contents. gRPC-Web and automatic schema discovery are outside this release.

### 24. Custom gateway filters

Set FORGE_PLUGINS_ALLOWED on the control plane and all gateways to the same comma-separated IDs. The default empty list disables filters. Local development enables trace-tag, require-idempotency and maintenance. In Gateway policy, add up to eight approved filters in execution order. Save and check deployment. The policy document stores the ordered plugins array.

- trace-tag copies the request ID into X-Forge-Plugin-Trace upstream and on the response. Unique IDs prevent cache reuse.
- require-idempotency requires an Idempotency-Key for POST, PUT and PATCH. The provider must implement deduplication.
- maintenance rejects requests with 503 before consuming quota.

Implement [GatewayPlugin](backend/common/src/main/java/dev/apiforge/common/GatewayPlugin.java) in a trusted Java 25 JAR. Providers run with full process privileges. Review every JAR in the loader directory. The allowlist controls selection and provides no code isolation. The gateway runs filters after authentication, before quotas and caching. Each provider receives immutable request metadata and earlier upstream tags. Return a rejection or up to eight tags per direction across the chain. The gateway strips caller-supplied X-Forge-Plugin-* headers and prefixes output tags with that namespace. An exception, unavailable selection or chain exceeding 250 ms fails closed with 503.

Build the [example provider](tests/ExamplePlugin.java) from the repository root after Maven verification. Use an empty directory for this example.

```sh
mkdir -p /tmp/forge-example/classes/META-INF/services /tmp/forge-example/plugins
javac -cp backend/common/target/classes -d /tmp/forge-example/classes tests/ExamplePlugin.java
echo example.ExamplePlugin > /tmp/forge-example/classes/META-INF/services/dev.apiforge.common.GatewayPlugin
jar --create --file /tmp/forge-example/plugins/example.jar -C /tmp/forge-example/classes .
export FORGE_PLUGINS_ALLOWED=trace-tag,verify-trace
java -Dloader.path=/tmp/forge-example/plugins -cp backend/gateway/target/gateway-*.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

Keep the normal gateway credentials and service settings. Install on all replicas before enabling publisher selection. Select trace-tag followed by verify-trace. Reversing them returns 403. Remove selections before uninstalling providers. Duplicate or missing approved providers prevent startup.
