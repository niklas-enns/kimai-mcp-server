# kimai-mcp-server

An [MCP](https://modelcontextprotocol.io/) server for the time-tracking software
[Kimai](https://www.kimai.org/). It lets AI assistants such as Claude find days with
missing working time, review what you booked on a day, and record timesheet entries for
you.

The server speaks MCP over stdio: your MCP client starts it as a local process.

> This is an independent project and is not affiliated with or endorsed by Kimai.

## Tools

| Tool                            | What it does                                                                                                   |
|---------------------------------|----------------------------------------------------------------------------------------------------------------|
| `summarize_current_month_gaps`  | Lists every workday from the 1st of the current month up to yesterday on which less than the daily target was tracked. |
| `summarize_previous_month_gaps` | The same for the whole previous month.                                                                         |
| `get_day_timesheets`            | Lists your timesheets of one day (default: today) with times, hours, project, activity and description. Entries crossing midnight count only with their hours on that day. |
| `create_timesheet_entry`        | Creates a finished timesheet entry. Infers project and activity where possible and asks only for the rest.     |
| `ping`                          | Checks that the server is running.                                                                             |

Workdays are Monday to Friday, excluding German public holidays of the configured state.
All tools act only on the Kimai user the API token belongs to.

`create_timesheet_entry` accepts entries from the 1st of the current month up to now; on
the 1st to 3rd of a month the last three days of the previous month are allowed as well.
Entries must not cross midnight or overlap existing timesheets.

## Requirements

- Java 21 or later
- A Kimai 2 instance and an API token: in Kimai, open your user profile, go to
  *API Access* and create a token.

## Installation

Download `kimai-mcp-server-<version>-runner.jar` from the
[latest release](https://github.com/niklas-enns/kimai-mcp-server/releases/latest).

Or build it yourself:

```shell
./mvnw -B package -DskipTests -Dquarkus.package.jar.type=uber-jar
# -> target/kimai-mcp-server-<version>-runner.jar
```

## Configuration

The server is configured through environment variables:

| Variable                   | Required | Default                        | Meaning                                                   |
|----------------------------|----------|--------------------------------|-----------------------------------------------------------|
| `KIMAI_URL`                | yes      |                                | Base URL of your Kimai, e.g. `https://kimai.example.com`  |
| `KIMAI_API_TOKEN`          | yes      |                                | Your Kimai API token                                      |
| `KIMAI_DAILY_TARGET_HOURS` | no       | `8`                            | Hours that should be tracked per workday                  |
| `KIMAI_HOLIDAY_STATE`      | no       | `nw`                           | German state code for public holidays (e.g. `by`, `be`)   |
| `KIMAI_HOLIDAY_API_URL`    | no       | `https://get.api-feiertage.de` | Base URL of the holiday API                               |

Missing or invalid values don't prevent startup; the tools report them when called. The
API token is never logged or returned in tool output.

### Public holidays

To exclude public holidays, the gap tools query the free third-party service
[api-feiertage.de](https://api-feiertage.de/). Each request sends only the year and the
configured state code; no Kimai data and no token leave your machine that way. If the
service is unreachable, the tools treat all weekdays as workdays and report a warning.

## Setup in an MCP client

**Claude Code:**

```shell
claude mcp add kimai \
  -e KIMAI_URL=https://kimai.example.com \
  -e KIMAI_API_TOKEN=your-token \
  -- java -jar /path/to/kimai-mcp-server-<version>-runner.jar
```

**Claude Desktop** and other clients with a JSON configuration:

```json
{
  "mcpServers": {
    "kimai": {
      "command": "java",
      "args": ["-jar", "/path/to/kimai-mcp-server-<version>-runner.jar"],
      "env": {
        "KIMAI_URL": "https://kimai.example.com",
        "KIMAI_API_TOKEN": "your-token"
      }
    }
  }
}
```

## Client permissions

The tool `create_timesheet_entry` writes to Kimai. MCP clients can ask before, or block,
individual tools. In Claude Code, for example, the following `settings.json` makes the
client ask before every call of the create tool (assuming the server is registered under
the name `kimai`):

```json
{ "permissions": { "ask": ["mcp__kimai__create_timesheet_entry"] } }
```

The server writes an entry directly when it can infer project and activity (from the
names the assistant passes as hints, from the latest entries with the same description,
or because there is only one option); the result states what was set and why. Only what
can't be inferred is asked via MCP elicitation, so the client permission above is the way
to confirm every write. Clients without elicitation support can only create entries whose
project and activity are both inferred.

The tool annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`) are only hints
that a client may ignore.

Times are sent to Kimai without a time zone offset, so Kimai interprets them in the Kimai
user's time zone. That time zone must match the time zone of the machine running this
adapter.

## Development

Built with Java 21, [Quarkus](https://quarkus.io/) and the
[Quarkus MCP Server](https://docs.quarkiverse.io/quarkus-mcp-server/dev/) extension.

```shell
./mvnw -B verify    # build and run all tests
```

Tests never call a real Kimai instance; the Kimai and holiday APIs are stubbed with
WireMock.

### How this project is built: werkstatt

This project is developed spec-first with
[werkstatt](https://github.com/niklas-enns/werkstatt), a tool for spec-driven development
with coding agents:

- Every feature starts as a spec in [`docs/specs/`](docs/specs/), approved by a human.
- Acceptance tests are derived from each spec into
  `src/test/java/de/openvalue/kimai/mcp/acceptance/` and locked: `.werkstatt/locks/` holds
  their checksums and copies, so agents can't change them to make them pass.
- Coding agents implement the spec until `./mvnw -B verify` is green, followed by an
  independent review.

`werkstatt.json` holds the project setup, and [`AGENTS.md`](AGENTS.md) the rules for
coding agents.

## License

Licensed under the [Apache License 2.0](LICENSE).
Copyright 2026 Niklas Enns.
