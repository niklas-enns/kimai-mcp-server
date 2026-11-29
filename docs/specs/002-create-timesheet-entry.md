---
id: 002
title: Create a finished timesheet entry with human confirmation
status: accepted
depends-on: [001]
---

# 002 – Create a finished timesheet entry with human confirmation

## Goal

After spec 001 has pointed out a gap, the AI assistant should be able to fill it: an MCP
tool creates one finished timesheet entry in Kimai for the token owner. Because this is
the first tool that writes, safety is the point: writes are confined to one small,
structurally checked class, and nothing is written unless a human confirms the exact
entry via MCP elicitation.

## Terms

- **Token owner**, **Running entry**: as in spec 001.
- **Local time**: wall-clock time in the time zone of the `java.time.Clock` bean (as in
  spec 001, rule 1). "Now", "today" and "current month" are taken from that bean too.
- **Entry**: the timesheet to create, given by date, begin time, end time, project ID,
  activity ID and an optional description.
- **Allowed period**: from the 1st of the current month 00:00 up to and including now
  (local time).
- **Overlap**: an existing timesheet of the token owner overlaps the entry if it starts
  before the entry's end and ends after the entry's begin (half-open intervals; touching,
  e.g. existing end 12:00 = new begin 12:00, is no overlap). A running entry is treated
  as ending infinitely late.
- **Write client**: the single production class `KimaiWriteClient`, the only code that
  sends non-GET requests to Kimai.
- **Confirmation**: an MCP elicitation request sent to the user before writing; only the
  action `accept` counts as confirmation.

## Rules

### Creating

1. The tool creates exactly one finished timesheet (with begin and end) for the token
   owner. It never updates or deletes timesheets and never starts timers. It does not
   send a `user` field, so Kimai assigns the entry to the token owner.
2. `date` is `YYYY-MM-DD`; `begin` and `end` are `HH:mm` (24 h) local times on that date.
   `end` must be strictly after `begin`; entries crossing midnight are not possible.
3. The whole entry must lie in the allowed period: `date` is in the current month and
   not after today, and if `date` is today, `end` is not after now (equal is allowed).
4. `projectId` and `activityId` are Kimai IDs (positive integers). Both are looked up in
   Kimai before asking the user, so the confirmation shows their names. Whether the
   activity may be used with the project is left to Kimai (rule 13).
5. `description` is optional, without length limit. Missing, empty or blank-only
   descriptions are treated as absent and not sent to Kimai.
6. The duration is the real elapsed time from begin to end in the Clock zone (so an entry
   from 01:00 to 04:00 on the night the clocks go back lasts 4 hours). It is shown in
   hours rounded half-up to 2 decimal places, printed with at least one decimal place
   (`3.0`, `3.5`, `0.33`).
6a. If `begin` or `end` does not exist on `date` in the Clock zone (skipped hour when
   daylight saving time starts) or occurs twice (repeated hour when it ends), the tool
   returns an error and writes nothing. If both are affected, `begin` is named. Entries
   that only span such a change are allowed.
7. Times are sent to Kimai as `yyyy-MM-ddTHH:mm:ss` without offset; Kimai interprets them
   in the token owner's Kimai time zone. The README states that this time zone must match
   the adapter machine's time zone.

### Order of steps and fail-closed behaviour

8. The tool processes a call in this order and stops at the first failing step:
   1. elicitation capability of the client,
   2. configuration (`KIMAI_URL`, `KIMAI_API_TOKEN`),
   3. argument validation (rules 2–6a),
   4. `GET` project, then `GET` activity,
   5. overlap check (rule 10),
   6. confirmation (rule 11),
   7. one `POST` via the write client.
9. If the client did not declare the elicitation capability, the tool returns an error
   and sends no request to Kimai at all (fail closed).
10. Overlap check: the tool reads all pages of the token owner's timesheets from the day
    before `date` 00:00 to the day after `date` 00:00. If at least one of them overlaps
    the entry, the tool returns an error naming the overlapping timesheet with the
    earliest begin, and does not ask or write. Exact duplicates are overlaps.
11. Confirmation: the tool sends one elicitation request whose message is the summary
    below and whose requested schema has no properties. Only `accept` leads to the
    `POST`. `decline`, `cancel`, a timeout or any elicitation failure lead to no write
    request.
12. At most one `POST` is sent per tool call; there are no retries.
13. If Kimai rejects the `POST` with HTTP 400, the error contains Kimai's validation
    messages (see *Errors*).
14. The API token is never part of tool output, the elicitation message, error messages
    or logs.

### Write boundary

15. `KimaiWriteClient` is the only production class that sends non-GET HTTP requests.
    Its only public method is a domain-specific `createTimesheet` with typed parameters
    (begin and end date-time, project ID, activity ID, optional description); it offers
    no generic "send path + body" method. It reads the Kimai URL and API token from
    configuration itself; callers never pass a URL, path, token or raw body.
16. Only the create tool's class (`CreateTimesheetEntryTool`) depends on
    `KimaiWriteClient`. Read-only tools – currently `summarize_current_month_gaps` – use a
    client without write methods.
17. The boundary is enforced by architecture tests with ArchUnit
    (`com.tngtech.archunit:archunit-junit5`, **test scope**). Reason for the dependency:
    it checks bytecode-level call and dependency rules that WireMock tests can't express.

### Documentation

18. The README has a section `## Client permissions` that explains:
    - MCP clients can ask before, or block, individual tools;
    - a Claude Code `settings.json` example that puts the create tool into
      `permissions.ask` (server name `kimai` in the example):
      ```json
      { "permissions": { "ask": ["mcp__kimai__create_timesheet_entry"] } }
      ```
    - that tool annotations (`readOnlyHint` etc.) are only hints the client may ignore,
      while the elicitation confirmation is enforced by the server;
    - that the Kimai user's time zone must match the adapter machine's (rule 7).

## Interface

### Configuration

Same keys as spec 001: `KIMAI_URL` (`kimai.url`) and `KIMAI_API_TOKEN`
(`kimai.api-token`), validated per call. No new configuration.

### Test hooks

As in spec 001 (`Clock` replaced via `QuarkusMock`, `Europe/Berlin`; Kimai stubbed with
WireMock; tools called via `McpAssured` over streamable HTTP). Additionally:

- **Elicitation**: `McpAssured` has no elicitation helper. Tests use a client that
  declares the elicitation capability, wait for the server's `elicitation/create`
  request with `waitForRequests`, and answer it (`accept` / `decline` / `cancel`) with
  `sendAndForget`. Tests for rule 9 use a client without the capability.
- **Architecture**: ArchUnit tests import the production classes
  (`de.openvalue.kimai.mcp..`, without test classes).

### MCP tool

| Tool | Arguments | Result |
|---|---|---|
| `create_timesheet_entry` | `date` (string, required), `begin` (string, required), `end` (string, required), `projectId` (integer, required), `activityId` (integer, required), `description` (string, optional) | Text content (below) |

Tool annotations: `readOnlyHint: false`, `destructiveHint: false`,
`idempotentHint: false`. The tool description states that the user is asked to confirm
before anything is written.

**Elicitation message** (lines separated by `\n`; description line shows `(none)` if
absent):

```
Create this Kimai timesheet entry?
Date: 2026-11-03
Time: 09:00-12:30 (3.5 h)
Project: Website Relaunch (ID 12)
Activity: Development (ID 7)
Description: Fix login bug
```

**Success result** (`isError: false`):

```
Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch", activity "Development".
```

**Not confirmed** (`isError: false`, nothing written):

| Elicitation response | Text |
|---|---|
| `decline` | `Not created: the user declined the entry.` |
| `cancel`, timeout or elicitation failure | `Not created: the confirmation was cancelled.` |

### Outgoing calls

All with header `Authorization: Bearer {KIMAI_API_TOKEN}`.

| Call | Details |
|---|---|
| `GET {KIMAI_URL}/api/projects/{projectId}` | Response JSON with `id`, `name`. 404 if unknown. |
| `GET {KIMAI_URL}/api/activities/{activityId}` | Response JSON with `id`, `name`. 404 if unknown. |
| `GET {KIMAI_URL}/api/timesheets` | Query `begin={date-1}T00:00:00`, `end={date+1}T00:00:00`, `page=N`; all pages via `X-Total-Pages`. Response as in spec 001, each timesheet also has `id`. |
| `POST {KIMAI_URL}/api/timesheets` | Header `Content-Type: application/json`; body `{"begin":"2026-11-03T09:00:00","end":"2026-11-03T12:30:00","project":12,"activity":7,"description":"Fix login bug"}` – no other fields; `description` omitted if absent. Any 2xx counts as success; the response JSON contains the new `id`. |

### Errors

Errors are returned with `isError: true` and exactly this text:

| Situation | Message |
|---|---|
| Client without elicitation capability | `The MCP client does not support elicitation, so the entry cannot be confirmed. Nothing was created.` |
| `KIMAI_URL` or `KIMAI_API_TOKEN` not set | `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.` |
| `date` not `YYYY-MM-DD` or not a real date | `Invalid date: expected YYYY-MM-DD.` |
| `begin` or `end` not `HH:mm` | `Invalid time: begin and end must be HH:mm.` |
| `end` not after `begin` | `Invalid time range: end must be after begin.` |
| `begin` or `end` skipped or repeated by a DST change | `Invalid time: <HH:mm> does not exist or is ambiguous on <date> because of a daylight saving time change.` |
| Outside the allowed period | `Entries can only be created from the 1st of the current month up to now.` |
| `projectId` or `activityId` ≤ 0 | `projectId and activityId must be positive integers.` |
| Project 404 | `Project <projectId> not found in Kimai.` |
| Activity 404 | `Activity <activityId> not found in Kimai.` |
| Overlap | `Overlaps existing timesheet <id> (<yyyy-MM-dd HH:mm>-<HH:mm or yyyy-MM-dd HH:mm if on another day, or "running">). Nothing was created.` |
| `POST` answered 400, body parseable | `Kimai rejected the timesheet (HTTP 400): <messages>` – `<messages>` are all entries of the `errors` arrays in Kimai's form-error body (`errors.children.<field>.errors` as `<field>: <message>`, top-level `errors.errors` as `<message>`), joined with `; ` |
| `POST` answered 400, body not parseable or without messages | `Kimai rejected the timesheet (HTTP 400).` |
| Any Kimai call answered 401/403 | `Kimai rejected the API token (HTTP <status>).` |
| Kimai unreachable or other non-2xx | `Kimai request failed: <HTTP status or "unreachable">.` |

## Acceptance criteria

Unless stated otherwise: now is Wednesday 2026-11-18 10:00 in `Europe/Berlin`;
`kimai.url` and `kimai.api-token` (`secret-token`) are set; the MCP client declares the
elicitation capability; Kimai returns project 12 `{"id":12,"name":"Website Relaunch"}`,
activity 7 `{"id":7,"name":"Development"}`, no timesheets (`X-Total-Pages: 1`), and
answers the `POST` with `200` and `{"id":4711, …}`. The call is
`create_timesheet_entry` with `date=2026-11-03`, `begin=09:00`, `end=12:30`,
`projectId=12`, `activityId=7`, `description="Fix login bug"` ("the default call"). All
times are local.

### AC-1: Confirmation shows a readable summary
- **Given** the defaults
- **When** the default call is made
- **Then** the client receives one elicitation request whose message is exactly `Create this Kimai timesheet entry?\nDate: 2026-11-03\nTime: 09:00-12:30 (3.5 h)\nProject: Website Relaunch (ID 12)\nActivity: Development (ID 7)\nDescription: Fix login bug` and whose requested schema has no properties

### AC-2: Accepted entry is written with exactly the expected body
- **Given** the defaults
- **When** the default call is made and the user accepts
- **Then** Kimai receives exactly one `POST /api/timesheets` with header `Authorization: Bearer secret-token` and JSON body `{"begin":"2026-11-03T09:00:00","end":"2026-11-03T12:30:00","project":12,"activity":7,"description":"Fix login bug"}`, and no `PUT`, `PATCH` or `DELETE`

### AC-3: Success result
- **Given** the defaults
- **When** the default call is made and the user accepts
- **Then** the result has `isError: false` and the text `Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch", activity "Development".`

### AC-4: Decline writes nothing
- **Given** the defaults
- **When** the default call is made and the user declines
- **Then** Kimai receives no non-GET request, and the result has `isError: false` and the text `Not created: the user declined the entry.`

### AC-5: Cancel writes nothing
- **Given** the defaults
- **When** the default call is made and the user cancels
- **Then** Kimai receives no non-GET request, and the result has `isError: false` and the text `Not created: the confirmation was cancelled.`

### AC-6: Client without elicitation fails closed
- **Given** the MCP client does not declare the elicitation capability
- **When** the default call is made
- **Then** the result has `isError: true` with the text `The MCP client does not support elicitation, so the entry cannot be confirmed. Nothing was created.`, and Kimai receives no request at all

### AC-7: Missing description
- **Given** the defaults
- **When** the default call is made with `description` omitted and the user accepts
- **Then** the elicitation message ends with `Description: (none)` and the `POST` body is exactly `{"begin":"2026-11-03T09:00:00","end":"2026-11-03T12:30:00","project":12,"activity":7}`

### AC-8: Blank description is treated as absent
- **Given** the defaults
- **When** the default call is made with `description="   "` and the user accepts
- **Then** the `POST` body contains no `description` field

### AC-9: Duration rounding
- **Given** the defaults
- **When** the call is made with `begin=09:00`, `end=09:20`
- **Then** the elicitation message contains the line `Time: 09:00-09:20 (0.33 h)`

### AC-10: Whole hours shown with one decimal
- **Given** the defaults
- **When** the call is made with `begin=09:00`, `end=12:00` and the user accepts
- **Then** the result text is `Created timesheet 4711 on 2026-11-03 09:00-12:00 (3.0 h), project "Website Relaunch", activity "Development".`

### AC-11: End not after begin
- **Given** the defaults
- **When** the call is made with `begin=12:00`, `end=12:00`
- **Then** the result has `isError: true` with `Invalid time range: end must be after begin.`, no elicitation request is sent and Kimai receives no request

### AC-12: Invalid date format
- **Given** the defaults
- **When** the call is made with `date=03.11.2026`
- **Then** the result has `isError: true` with `Invalid date: expected YYYY-MM-DD.` and Kimai receives no request

### AC-13: Invalid time format
- **Given** the defaults
- **When** the call is made with `begin=9`
- **Then** the result has `isError: true` with `Invalid time: begin and end must be HH:mm.` and Kimai receives no request

### AC-14: Date in a previous month is rejected
- **Given** the defaults
- **When** the call is made with `date=2026-10-30`
- **Then** the result has `isError: true` with `Entries can only be created from the 1st of the current month up to now.` and Kimai receives no request

### AC-15: Future date is rejected
- **Given** the defaults
- **When** the call is made with `date=2026-11-19`
- **Then** the result has `isError: true` with `Entries can only be created from the 1st of the current month up to now.` and Kimai receives no request

### AC-16: Today with end in the future is rejected
- **Given** the defaults
- **When** the call is made with `date=2026-11-18`, `begin=09:00`, `end=10:30`
- **Then** the result has `isError: true` with `Entries can only be created from the 1st of the current month up to now.` and Kimai receives no request

### AC-17: Today ending exactly now is allowed
- **Given** the defaults
- **When** the call is made with `date=2026-11-18`, `begin=08:00`, `end=10:00` and the user accepts
- **Then** Kimai receives one `POST` with `"begin":"2026-11-18T08:00:00"` and `"end":"2026-11-18T10:00:00"`

### AC-18: First of the month is allowed
- **Given** the defaults
- **When** the call is made with `date=2026-11-01` and the user accepts
- **Then** Kimai receives one `POST /api/timesheets`

### AC-19: Non-positive ID
- **Given** the defaults
- **When** the call is made with `projectId=0`
- **Then** the result has `isError: true` with `projectId and activityId must be positive integers.` and Kimai receives no request

### AC-20: Unknown project
- **Given** Kimai answers `GET /api/projects/99` with 404
- **When** the call is made with `projectId=99`
- **Then** the result has `isError: true` with `Project 99 not found in Kimai.`, no elicitation request is sent and Kimai receives no non-GET request

### AC-21: Unknown activity
- **Given** Kimai answers `GET /api/activities/98` with 404
- **When** the call is made with `activityId=98`
- **Then** the result has `isError: true` with `Activity 98 not found in Kimai.`, no elicitation request is sent and Kimai receives no non-GET request

### AC-22: Overlap check queries the surrounding days
- **Given** the defaults
- **When** the default call is made
- **Then** Kimai receives `GET /api/timesheets` with query parameters `begin=2026-11-02T00:00:00` and `end=2026-11-04T00:00:00`

### AC-23: Overlapping entry is rejected
- **Given** Kimai returns timesheet `{"id":500,"begin":"2026-11-03T11:00:00+0100","end":"2026-11-03T13:00:00+0100"}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 500 (2026-11-03 11:00-13:00). Nothing was created.`, no elicitation request is sent and Kimai receives no non-GET request

### AC-24: Touching entry is not an overlap
- **Given** Kimai returns timesheet `{"id":501,"begin":"2026-11-03T12:30:00+0100","end":"2026-11-03T14:00:00+0100"}`
- **When** the default call is made and the user accepts
- **Then** Kimai receives one `POST /api/timesheets`

### AC-25: Entry from the previous evening overlapping is rejected
- **Given** Kimai returns timesheet `{"id":502,"begin":"2026-11-02T22:00:00+0100","end":"2026-11-03T09:30:00+0100"}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 502 (2026-11-02 22:00-2026-11-03 09:30). Nothing was created.`

### AC-26: Running entry overlapping is rejected
- **Given** Kimai returns timesheet `{"id":503,"begin":"2026-11-03T08:00:00+0100","end":null}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 503 (2026-11-03 08:00-running). Nothing was created.`

### AC-27: Earliest overlapping entry is named
- **Given** Kimai returns timesheets `{"id":601,"begin":"2026-11-03T11:00:00+0100","end":"2026-11-03T12:00:00+0100"}` and `{"id":600,"begin":"2026-11-03T10:00:00+0100","end":"2026-11-03T10:30:00+0100"}`
- **When** the default call is made
- **Then** the error text is `Overlaps existing timesheet 600 (2026-11-03 10:00-10:30). Nothing was created.`

### AC-28: Overlap check reads all pages
- **Given** Kimai answers `page=1` with `X-Total-Pages: 2` and no timesheets, and `page=2` with timesheet `{"id":504,"begin":"2026-11-03T10:00:00+0100","end":"2026-11-03T11:00:00+0100"}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 504 (2026-11-03 10:00-11:00). Nothing was created.`

### AC-29: Kimai validation error is passed through
- **Given** Kimai answers the `POST` with 400 and body `{"code":400,"message":"Validation Failed","errors":{"children":{"activity":{"errors":["This activity is not allowed for the project."]}}}}`
- **When** the default call is made and the user accepts
- **Then** the result has `isError: true` with `Kimai rejected the timesheet (HTTP 400): activity: This activity is not allowed for the project.`

### AC-30: Unparseable 400 body
- **Given** Kimai answers the `POST` with 400 and body `oops`
- **When** the default call is made and the user accepts
- **Then** the result has `isError: true` with `Kimai rejected the timesheet (HTTP 400).`

### AC-31: Server error on POST is not retried
- **Given** Kimai answers the `POST` with 503
- **When** the default call is made and the user accepts
- **Then** the result has `isError: true` with `Kimai request failed: HTTP 503.` and Kimai received exactly one `POST`

### AC-32: Rejected token does not leak
- **Given** Kimai answers `GET /api/projects/12` with 401
- **When** the default call is made
- **Then** the result has `isError: true` with `Kimai rejected the API token (HTTP 401).` and the text does not contain `secret-token`

### AC-33: Missing configuration
- **Given** `KIMAI_API_TOKEN` is not set
- **When** the default call is made
- **Then** the result has `isError: true` with `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.` and no elicitation request is sent

### AC-34: Tool annotations
- **When** the client lists the tools
- **Then** `create_timesheet_entry` has the annotations `readOnlyHint: false`, `destructiveHint: false` and `idempotentHint: false`

### AC-35: Read-only tool only reads
- **Given** the setup of spec 001's AC-2 (timesheets on 2026-11-03)
- **When** `summarize_current_month_gaps` is called
- **Then** every request Kimai receives uses the method `GET`

### AC-36: Only the write client sends non-GET requests
- **Given** the production classes
- **When** the ArchUnit rules are evaluated
- **Then** no class other than `KimaiWriteClient` calls `java.net.http.HttpRequest.Builder#POST`, `#PUT`, `#DELETE` or `#method`, and no production class uses `java.net.HttpURLConnection`

### AC-37: Write client is only used by the create tool
- **Given** the production classes
- **When** the ArchUnit rules are evaluated
- **Then** no class other than `CreateTimesheetEntryTool` depends on `KimaiWriteClient`; in particular `CurrentMonthGapsTool` does not

### AC-38: Write client has a narrow interface
- **Given** the production classes
- **When** the ArchUnit rules are evaluated
- **Then** `KimaiWriteClient`'s only public method (besides those inherited from `Object`) is `createTimesheet`, with exactly the parameter types `LocalDateTime` (begin), `LocalDateTime` (end), `long` (project ID), `long` (activity ID), `Optional<String>` (description)

### AC-39: README documents client permissions
- **Given** the repository
- **When** `README.md` is read
- **Then** it contains a section `## Client permissions` that contains `"ask"` and `mcp__kimai__create_timesheet_entry` in a `json` code block, and mentions that tool annotations are hints the client may ignore

### AC-40: Time skipped by the DST start is rejected
- **Given** now is Monday 2027-03-29 10:00
- **When** the call is made with `date=2027-03-28`, `begin=02:30`, `end=04:00`
- **Then** the result has `isError: true` with `Invalid time: 02:30 does not exist or is ambiguous on 2027-03-28 because of a daylight saving time change.` and Kimai receives no request

### AC-41: Time repeated by the DST end is rejected
- **Given** now is Monday 2026-10-26 10:00
- **When** the call is made with `date=2026-10-25`, `begin=01:00`, `end=02:30`
- **Then** the result has `isError: true` with `Invalid time: 02:30 does not exist or is ambiguous on 2026-10-25 because of a daylight saving time change.` and Kimai receives no request

### AC-42: Entry spanning the DST end counts real elapsed time
- **Given** now is Monday 2026-10-26 10:00 and Kimai returns no timesheets
- **When** the call is made with `date=2026-10-25`, `begin=01:00`, `end=04:00`
- **Then** the elicitation message contains the line `Time: 01:00-04:00 (4.0 h)`

## Out of scope

- Updating, deleting, restarting or stopping timesheets; starting timers.
- Creating several entries per call, or entries for other users.
- Entries crossing midnight; entries before the current month or in the future.
- Looking up projects or activities by name, and listing them.
- Tags, rates, billable flags, fixed rates, `exported` or any other timesheet field.
- Confirmation channels other than MCP elicitation; bypassing confirmation via config.
- Converting between the adapter's time zone and a differing Kimai user time zone.

## Open questions

