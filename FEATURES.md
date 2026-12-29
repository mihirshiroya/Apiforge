# APIForge feature checklist

The first launch added JWT and weighted routing. This increment follows the next gateway priorities in the PRD, with a portable developer workflow to exercise them.

## Research and decisions

- [HTTP caching, RFC 9111 sections 3–5](https://github.com/httpwg/http-core/blob/main/rfc9111.xml) requires respecting explicit storage restrictions, authorization and freshness. Accept only a narrow subset of public JSON responses. Run authentication and quotas on every hit.
- [Kong decK diff](https://github.com/Kong/deck/blob/main/cmd/gateway_diff.go) compares desired and current configuration before sync. Give publishers a reviewable policy document with an optimistic revision check.
- [OpenAPI 3.0.3 Media Type Object](https://github.com/OAI/OpenAPI-Specification/blob/main/versions/3.0.3.md#media-type-object) describes inline examples and named examples. Use them to exercise success and error handling without contacting a real provider.
- [Postman's collection SDK fixture](https://github.com/postmanlabs/postman-collection/blob/develop/examples/nested-v2-collection.json) groups named requests in one file. Generate requests from the same operation list as the console and keep credentials out of exports.

## Delivery

- [ ] 15. Per-version GET caching, bounded freshness, bypass, invalidation and hit diagnostics.
- [ ] 16. Declarative gateway policies with JSON export, validation, change preview and guarded apply.
- [ ] 17. Sandbox responses from OpenAPI examples, scenario selection and error simulation.
- [ ] 18. Portable Postman collections, reusable URL parameters and interactive query parameters.
