# Project Instructions

## Project
Centralized Bill and Payment Tracking System for Raymond.
Single-client financial application handling confidential data.

## Technology Stack
- Java 21, Spring Boot 4.2.0, Maven Wrapper
- PostgreSQL 17, Spring JDBC, Flyway, HikariCP
- Spring Security, Thymeleaf
- Tailwind CSS v4, vanilla JavaScript, local Lucide icons
- PWA, Docker Compose, GitHub Actions
- JUnit, Mockito, MockMvc, Testcontainers

## Architecture
- Separate controllers, services, repositories and domain models.
- Use parameterized SQL and Spring JDBC.
- No JPA, Hibernate or ORM.
- Use Flyway for database schema changes.
- Use BigDecimal for monetary calculations.
- Use UTC for timestamps and Asia/Kolkata for business dates.
- Derive financial balances and due statuses where appropriate.
- Preserve existing reusable UI components and navigation.

## Security
- Preserve authentication, authorization and CSRF protection.
- Never hardcode, expose or commit actual credentials.
- Never access confidential client Excel files.
- Use synthetic data for development and testing.
- Never cache financial data or authenticated pages offline.
- Do not weaken security to make tests pass.

## Development
- Implement only the requested scope.
- Inspect only relevant files.
- Reuse existing code and dependencies.
- Avoid unnecessary abstractions and refactoring.
- Do not change dependency versions without approval.
- Do not introduce additional frameworks unnecessarily.
- Do not commit, push or merge unless explicitly requested.

## Testing
- Use isolated PostgreSQL Testcontainers for integration tests.
- Never run tests against development or production databases.
- Do not disable or skip failing tests.
- Full build verification will normally be executed manually.
- Avoid repeated builds unless needed to diagnose a failure.

## Responses
- Keep explanations and implementation summaries concise.
- Report changed files, verification results and blockers.
- Do not repeat project context or completed requirements.
- Stop after completing the requested task.

## Performance
- Use server-side pagination, filtering, sorting and aggregation.
- Avoid unbounded queries, SELECT * and N+1 query patterns.
- Use appropriate indexes without redundant indexing.
- Use batch operations for Excel imports.
- Use transactions and concurrency protection for financial writes.
- Use asynchronous REST requests for page-level interactions.
- Update affected DOM elements instead of reloading entire pages.
- Preserve scroll position, active filters and pagination state.
- Debounce search and cancel outdated requests.
- Prevent duplicate submissions and handle request failures.
- Do not cache confidential financial data offline.
- Measure performance before introducing additional complexity.
- Do not introduce caching infrastructure without a demonstrated need.