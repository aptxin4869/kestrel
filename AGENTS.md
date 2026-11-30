# Repository Guidelines

This repository is at its foundation milestone. Product scope is in `KESTREL.md`; implementation order and gates are in `docs/roadmap.md`. Do not expose routes or UI controls without working backend behavior and acceptance coverage.

## Project Structure & Module Organization

Keep Spring Boot modules under `src/backend/`, the Next.js dashboard under `src/frontend/`, SDKs under `src/sdk/`, cross-service tests under `tests/`, infrastructure under `infra/`, and architecture/contracts under `docs/`. Keep module-local tests beside backend/frontend code. Keep generated output out of source directories.

## Build, Test, and Development Commands

`docker compose up -d` starts local PostgreSQL, ClickHouse, and Redis; `docker compose config --quiet` validates Compose configuration; `bash scripts/check-foundation.sh` runs the foundation gate. `bash scripts/check-backend.sh` builds and checks Spring Boot; `bash scripts/check-identity.sh` runs identity acceptance checks; `bash scripts/check-logs.sh` verifies the log path; `bash scripts/check-frontend.sh` builds and checks Next.js. The backend build uses Java 21 and Maven 3.9 inside Docker; the frontend build uses Node.js 22.
`bash scripts/check-errors.sh` verifies error ingestion and issue workflow. `npm test --prefix src/sdk/node` runs the dependency-free Node.js SDK unit tests. `node scripts/check-node-sdk.mjs` checks SDK integration against running local services.
`bash scripts/check-overview.sh` verifies real overview aggregates and tenant isolation.
`bash scripts/check-alerts.sh` verifies error count alerts against a local fake Telegram server.
`bash scripts/check-java-sdk.sh` runs Java SDK unit tests in a Java 21 Maven container.
`bash scripts/check-java-sdk-integration.sh` sends a Java SDK log through the local stack and reads it back.
`php src/sdk/php/tests/run.php` runs PHP SDK unit tests. `bash scripts/check-php-sdk.sh` sends a PHP SDK log through the local stack and reads it back.
`bash scripts/check-ci.sh` runs the full Phase 1 gate; pass `static` or `integration` to run one part. The public API is documented in `docs/api.md`, and local staging operations are in `docs/deployment.md`.
`.gitlab-ci.yml` runs the gate on a dedicated shell runner tagged `kestrel-shell`; `.github/workflows/ci.yml` provides the same gate on GitHub Actions.

## Coding Style & Naming Conventions

Follow the formatter and linter chosen with the first implementation, and commit their configuration. Use consistent indentation within each language; avoid mixing tabs and spaces in a file. Name files and modules for their purpose, keep functions focused, and use the language's usual naming conventions. Run formatting and lint checks before opening a pull request.

## Testing Guidelines

Backend unit tests use JUnit 5 through Spring Boot Test and run with `mvn test` inside `src/backend` or through the Docker build in `bash scripts/check-backend.sh`. Node SDK tests use `node --test` through `npm test --prefix src/sdk/node`. Add focused tests beside behavior changes; use root-level `scripts/check-*.sh` for cross-service acceptance checks.

## Commit & Pull Request Guidelines

There is no Git history from which to infer a commit convention. Use short, imperative commit subjects (for example, `Add user settings validation`) and keep unrelated changes separate. Pull requests should explain the change, link relevant issues, list the checks run, and include screenshots for visible UI changes. Call out any setup or migration steps reviewers need.
