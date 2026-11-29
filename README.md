# kimai-mcp-server

This project uses Quarkus, the Supersonic Subatomic Java Framework.

If you want to learn more about Quarkus, please visit its website: <https://quarkus.io/>.

## Running the application in dev mode

You can run your application in dev mode that enables live coding using:

```shell script
./mvnw quarkus:dev
```

> **_NOTE:_**  Quarkus now ships with a Dev UI, which is available in dev mode only at <http://localhost:8080/q/dev/>.

## Packaging and running the application

The application can be packaged using:

```shell script
./mvnw package
```

It produces the `quarkus-run.jar` file in the `target/quarkus-app/` directory.
Be aware that it’s not an _über-jar_ as the dependencies are copied into the `target/quarkus-app/lib/` directory.

The application is now runnable using `java -jar target/quarkus-app/quarkus-run.jar`.

If you want to build an _über-jar_, execute the following command:

```shell script
./mvnw package -Dquarkus.package.jar.type=uber-jar
```

The application, packaged as an _über-jar_, is now runnable using `java -jar target/*-runner.jar`.

## Creating a native executable

You can create a native executable using:

```shell script
./mvnw package -Dnative
```

Or, if you don't have GraalVM installed, you can run the native executable build in a container using:

```shell script
./mvnw package -Dnative -Dquarkus.native.container-build=true
```

You can then execute your native executable with: `./target/kimai-mcp-server-1.0.0-SNAPSHOT-runner`

If you want to learn more about building native executables, please consult <https://quarkus.io/guides/maven-tooling>.

## Client permissions

The tool `create_timesheet_entry` writes to Kimai. MCP clients can ask before, or block,
individual tools. In Claude Code, for example, the following `settings.json` makes the
client ask before every call of the create tool (assuming the server is registered under
the name `kimai`):

```json
{ "permissions": { "ask": ["mcp__kimai__create_timesheet_entry"] } }
```

The server writes an entry directly when it can infer project and activity (from the
names the assistant passes as hints, from this month's entries with the same description,
or because there is only one option); the result states what was set and why. Only what
can't be inferred is asked via MCP elicitation, so the client permission above is the way
to confirm every write. Clients without elicitation support can only create entries whose
project and activity are both inferred.

The tool annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`) are only hints
that a client may ignore.

Times are sent to Kimai without a time zone offset, so Kimai interprets them in the Kimai
user's time zone. That time zone must match the time zone of the machine running this
adapter.

## Related Guides

- MCP Server - STDIO ([guide](https://docs.quarkiverse.io/quarkus-mcp-server/dev/)): The STDIO transport the MCP server.
