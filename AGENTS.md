# AGENTS.md – Kimai MCP Adapter

This document is for coding agents. It describes what the project is, how to build and
check it, and which rules apply.

## What is it about?

An MCP (Model Context Protocol) server that wraps the REST API of the Kimai time-tracking
software, such as timesheets, projects, activities and customers. AI assistants like Claude
use it as tools to read and record working time. It runs as a stdio MCP server that the MCP
client starts.

Business requirements live **exclusively** in `docs/specs/`. Whatever isn't there
hasn't been requested. When in doubt: ask instead of guessing.

## Build and check

| Purpose                  | Command                                                            |
|--------------------------|--------------------------------------------------------------------|
| Build and run all tests  | `./mvnw -B verify`                                                 |
| Start the application    | `./mvnw -B package -DskipTests && java -jar target/quarkus-app/quarkus-run.jar` (speaks MCP over stdin/stdout) |
| Run a single test        | `./mvnw -B test -Dtest=<TestClass>`                                |

A task is only done when `./mvnw -B verify` is green.

## Structure

- `docs/specs/` – specs, one file per feature. Only humans approve specs.
- `src/test/java/de/openvalue/kimai/mcp/acceptance/` – acceptance tests, derived from specs.
  **Don't change them** to make them pass. If an acceptance test seems wrong: stop and
  report it.
- `src/main/java/de/openvalue/kimai/mcp/` – production code. MCP tools are CDI beans with
  `@Tool` methods (see `PingTool`).
- `src/main/resources/application.properties` – configuration. The `%test` profile
  disables the stdio transport.
- `src/test/java/de/openvalue/kimai/mcp/` – other tests (`@QuarkusTest`, JUnit 5).

## Conventions

- Java 21, Quarkus 3.40 with `quarkus-mcp-server-stdio` (Quarkiverse), Maven wrapper.
- Tests never call a real Kimai instance: stub the Kimai REST API with WireMock.
- Don't add a dependency without a stated reason. Prefer Quarkus extensions.
- Never log the Kimai API token, and never return it in tool output or error messages.
- With stdio, stdout belongs to the MCP protocol: never write to `System.out`.
- Write code, identifiers, comments and tool descriptions in English.
