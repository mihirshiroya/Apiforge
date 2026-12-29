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
- [ ] 17. Sandbox responses from OpenAPI examples, scenario selection and error simulation.
- [ ] 18. Portable Postman collections, reusable URL parameters and interactive query parameters.

## Response caching

Set FORGE_CACHE_ENABLED=true on gateways (enabled in ./dev). In Gateway policy set a TTL of 1–300 seconds. Zero disables caching. Use only on read-heavy routes that tolerate stale reads across replicas. Each node has a 16 MiB weighted budget. A write invalidates its local version entries. Saving a policy changes the revision across replicas on refresh.

Only 200 JSON GET responses of known length up to 64 KiB with **Cache-Control: public, max-age=N** are eligible. The effective lifetime is capped by the remaining upstream freshness. Requests with cookies, conditionals, range or cache directives bypass storage and lookup. Canary and deprecated versions skip caching. Hits are scoped to the tenant, version, revision, key, URL and request header variant. Hits consume quota and count as billable successes. Inspect X-Forge-Cache or the console for HIT, MISS or BYPASS. MISS includes responses that were ultimately ineligible for storage.

## Policy documents

Enable FORGE_CONFIG_ENABLED=true in the control plane (included in ./dev). Open an active API version, expand Import or export policy and load the current configuration. Download JSON for version control, edit the policy fields and preview before applying. The version identifier and revision prevent applying a document to the wrong resource or overwriting a newer configuration.

For automation, use the control-plane bearer token with GET /api/v1/tenants/{tenant}/versions/{version}/configuration. POST the edited document to the same path with /preview appended. PUT to the original path to apply it. Both return the field changes. A stale revision returns 409. No-op applies skip audit and deployment. The document covers one gateway policy, excluding credentials, plans and the API specification.
