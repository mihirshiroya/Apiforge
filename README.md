# APIForge

Step 1 of the API management platform. This foundation includes three runnable Spring Boot services, a shared Maven module and a React portal. The catalog is an empty state. The status page reads live health responses. No tenant accounts or API routes are provisioned yet.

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
