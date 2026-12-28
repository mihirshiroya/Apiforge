# Local release gate

The performance gate is open. Running SOAK_TEST=1 DURATION=10s bash tests/routes.sh with k6 at 2,000 arrivals/s alongside the gateway and local dependencies completed 1,023 HTTP requests with zero HTTP failures and dropped 18,979 iterations. End-to-end p95 was 7.06 seconds and p99 was 7.37 seconds. This overloaded shared environment cannot establish the incremental gateway budget of 15/40 ms. Repeat with a separate load generator, warmed four-core gateway, direct upstream baseline and sustained soak before release. A JFR recording and Prometheus scrape were captured locally.

Earlier local checks observed refresh in 973 and 2,471 ms, a fixed limit of 100 accepts in 200 attempts across two gateways, and recovery after Kafka restart. These samples do not establish fleet propagation percentiles, event loss, long-run quota accuracy or monthly availability. Measure those against production-like infrastructure. Console navigation passed keyboard and viewport smoke checks at 390 and 1280 pixels.

Trivy reported zero critical findings on scanned project manifests. Maven resolution warnings limit coverage. Scan packaged images separately with deploy/monitoring/check-security and image tags. Require complete dependency coverage, TLS verification, tenant authorization review and an OWASP API Top 10 review before production.

Trivy 0.69.3 subsequently scanned all four local Step 13 images, including the packaged Java applications, with zero reported critical findings. The scanner warned about Alpine 3.24 lifecycle metadata and incomplete dependency versions in Maven source manifests. Repeat image scans for each new revision.
