---
id: 002
title: Create a finished timesheet entry with inferred or picked project and activity
status: approved
depends-on: [001]
---

# 002 – Create a finished timesheet entry with inferred or picked project and activity

## Goal

After spec 001 has pointed out a gap, the AI assistant should be able to fill it: an MCP
tool creates one finished timesheet entry in Kimai for the token owner. Project and
activity are inferred automatically where that's unambiguous – from names the AI passes
as hints, from the latest entries with the same description, or because there is only
one option – and written directly; the result tells the user what was set and why. Only
what can't be inferred is asked via MCP elicitation. Writes stay confined to one small,
structurally checked class.

## Terms

- **Token owner**, **Running entry**: as in spec 001.
- **Local time**: wall-clock time in the time zone of the `java.time.Clock` bean (as in
  spec 001, rule 1). "Now", "today" and "current month" are taken from that bean too.
- **Entry**: the timesheet to create, given by date, begin time, end time and an
  optional description, plus a project and an activity that are inferred or picked.
- **Grace window**: the 1st, 2nd and 3rd day of the current month (local time).
- **Allowed period**: up to and including now (local time), starting at
  - 00:00 of the third-to-last day of the previous month while today is in the grace
    window (on 2026-12-01 to 2026-12-03: from 2026-11-28; on 2027-03-01: from 2027-02-26;
    on 2028-03-01: from 2028-02-27),
  - otherwise 00:00 of the 1st of the current month.
- **Period start**: the first day of the allowed period, as `yyyy-MM-dd`.
- **Overlap**: an existing timesheet of the token owner overlaps the entry if it starts
  before the entry's end and ends after the entry's begin (half-open intervals; touching,
  e.g. existing end 12:00 = new begin 12:00, is no overlap). A running entry is treated
  as ending infinitely late.
- **Hint**: the optional tool arguments `project` and `activity` – free-text names the AI
  assistant took from the conversation. Missing, empty or blank-only hints are absent.
- **Project title**: `<project name> (<customer name>)`, e.g. `Website Relaunch (ACME)`.
- **Recent timesheets**: the token owner's 10 latest timesheets by begin time that have
  ended by now (end not after now), from any month, as returned by the recent query
  (see *Outgoing calls*). Running entries and entries ending after now are never recent
  timesheets: if Kimai returns any, the tool ignores them. There are fewer than 10 if the
  token owner has fewer, or if the tool ignored any. They order the project prompt
  (rule 4) and are the source of history matches.
- **History match**: a recent timesheet whose description, trimmed and compared
  case-insensitively, equals the entry's description. Timesheets without description
  never match.
- **Inferred**: set by the tool without asking the user (rules 4a–4d). **Picked**: chosen
  by the user in a prompt.
- **Write client**: the single production class `KimaiWriteClient`, the only code that
  sends non-GET requests to Kimai.
- **Project prompt**: the elicitation request in which the user picks the project.
- **Activity prompt**: the elicitation request in which the user picks the activity; it
  shows the entry, and accepting it confirms the entry.
- **Stateful / stateless protocol version**: MCP protocol versions before `2026-07-28`
  are stateful: the server may send requests (`elicitation/create`) to the client while
  a tool call is running. From `2026-07-28` on they are stateless: the server can't, and
  asks for input with Multi Round-Trip Requests (MRTR) instead (rules 14b–14f).
- **Round**: with a stateless protocol version, one `tools/call` request of the client.
  The first round has no `inputResponses`; each later round is the client's retry of the
  same call with the user's answers in `inputResponses` and the echoed `requestState`.

## Rules

### Creating

1. The tool creates exactly one finished timesheet (with begin and end) for the token
   owner. It never updates or deletes timesheets and never starts timers. It does not
   send a `user` field, so Kimai assigns the entry to the token owner.
2. `date` is `YYYY-MM-DD`; `begin` and `end` are `HH:mm` (24 h) local times on that date.
   `end` must be strictly after `begin`; entries crossing midnight are not possible.
3. The whole entry must lie in the allowed period: `date` is not before the period start
   and not after today, and if `date` is today, `end` is not after now (equal is
   allowed). Outside the grace window the period start is the 1st of the current month;
   inside it, the last three days of the previous month are allowed as well, earlier
   days of the previous month are not.
4. Project and activity are never passed as IDs. The tool first tries to infer each
   (rules 4a–4d); only what can't be inferred is asked in a prompt. The prompts offer:
   - **Projects**: all visible projects Kimai returns for the token owner. Projects that
     appear in the recent timesheets come first, the one with the latest such
     timesheet first; all others follow alphabetically by name (case-insensitive), then
     by customer name.
   - **Activities**: all visible activities Kimai returns for the project (inferred or
     picked; global and project-specific), alphabetically by name (case-insensitive).
   - Whether the activity may be used with the project is left to Kimai (rule 13).
4a. **Project inference**, first rule that yields exactly one visible project wins:
   1. *Hint*: the visible project whose name or project title equals the `project` hint
      (case-insensitive), if exactly one does; otherwise the visible project whose project
      title contains the hint (case-insensitive), if exactly one does.
   2. *Earlier entries*: if the description is present, there is at least one history
      match, and all history matches have the same project, and that project is visible.
   3. *Only option*: Kimai returns exactly one visible project.
   A hint that matches no project or several projects is ignored; the next rule applies.
4b. **Activity inference**, for the project that was inferred or picked; first rule that
   yields exactly one visible activity of that project wins:
   1. *Hint*: as in 4a.1 with the `activity` hint, compared with the activity name only.
   2. *Earlier entries*: if the description is present, there is at least one history
      match on this project, all history matches on this project have the same activity,
      and that activity is among the project's visible activities. History matches on
      other projects are ignored.
   3. *Only option*: Kimai returns exactly one visible activity for the project.
4c. If the project is not inferred, the user picks it in the project prompt. If the
   activity is not inferred, the user picks it in the activity prompt. If both are
   inferred, no prompt is shown. If the user picks the project and the activity is then
   inferred, the entry is written right after the project pick, without an activity
   prompt.
4d. The success result reports for project and activity how they were set: `(inferred
   from hint)`, `(inferred from earlier entries)`, `(only option)`, or nothing if picked.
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
   1. configuration (`KIMAI_URL`, `KIMAI_API_TOKEN`),
   2. argument validation (rules 2–6a),
   3. overlap check (rule 10),
   4. `GET` projects and the recent timesheets,
   5. project inference (rule 4a); if not inferred: elicitation capability (rule 9),
      then project prompt,
   6. `GET` activities of the project,
   7. activity inference (rule 4b); if not inferred: elicitation capability (rule 9),
      then activity prompt,
   8. one `POST` via the write client.
9. The elicitation capability of the client is only checked when a prompt is needed. If
   the client did not declare it, the tool returns an error and writes nothing (fail
   closed). Entries whose project and activity are both inferred are written without it.
10. Overlap check: the tool reads all pages of the token owner's timesheets from the day
    before `date` 00:00 to the day after `date` 00:00. If at least one of them overlaps
    the entry, the tool returns an error naming the overlapping timesheet with the
    earliest begin, and does not ask or write. Exact duplicates are overlaps.
11. Prompts: only `accept` with a value that was offered continues. `decline`, `cancel`,
    a timeout, any elicitation failure, or an accepted value that wasn't offered lead to
    no write request. If Kimai returns no visible project, or no visible activity for
    the project, the tool returns an error and writes nothing.
12. At most one `POST` is sent per tool call; there are no retries.
13. If Kimai rejects the `POST` with HTTP 400, the error contains Kimai's validation
    messages (see *Errors*).
14. The API token is never part of tool output, elicitation messages, error messages
    or logs.
14a. If an elicitation fails with an exception (rule 11), the tool logs a warning with
    the exception's class and message to stderr before returning the cancelled result.

### Prompts with a stateless protocol version (MRTR)

14b. With a stateful protocol version the tool sends the prompts as `elicitation/create`
    requests during the call. With a stateless one it sends no request to the client;
    instead it ends a round with an `input_required` result (`resultType:
    "input_required"`) that carries exactly one input request – the project prompt under
    the key `project`, or the activity prompt under the key `activity`, each as
    `{"method":"elicitation/create","params":{…}}` with the same message and schema as in
    the stateful case – and a `requestState`.
14c. Every round runs steps 1–4 of rule 8 again (configuration, arguments, overlap check,
    projects and recent timesheets). A failing step ends the round with its error, as in
    the stateful case; in particular nothing is written if an overlapping entry appeared
    in the meantime.
14d. Rounds:
    - **First round** (no `requestState`): steps 5–8 run as in the stateful case, except
      that a needed prompt ends the round with `input_required`. If both project and
      activity are inferred, the entry is written in this round. The `requestState`
      binds the call's arguments (`date`, `begin`, `end`, `description`, `project`,
      `activity`) and, for an activity prompt, the inferred project and how it was set.
    - **Project answered** (`requestState` without project): the answer under
      `inputResponses.project` is evaluated as in rule 11. If a project is picked, the
      tool runs steps 6–7: if the activity is inferred, it writes in this round;
      otherwise it returns `input_required` with the activity prompt, and the
      `requestState` also binds the picked project.
    - **Activity answered** (`requestState` with project): the bound project must still
      be among the visible projects; the tool runs step 6 again, evaluates
      `inputResponses.activity` as in rule 11, and on acceptance runs step 8. The success
      result reports the project as it was set in the earlier round (rule 4d).
14e. `requestState` is opaque to the client and not trusted by the server. If it is
    malformed, does not match the call's arguments, names a project that isn't visible
    any more, or the answer the round expects is missing from `inputResponses`, the
    result is `Not created: the confirmation was cancelled.` and nothing is written.
14f. Rule 12 applies per round: at most one `POST` per round, and only in the round
    where the last needed decision was made (or the first round if nothing was asked).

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
    (`com.tngtech.archunit:archunit-junit5`, test scope, already in `pom.xml`). Reason
    for the dependency: it checks bytecode-level call and dependency rules that WireMock
    tests can't express.

### Documentation

18. The README has a section `## Client permissions` that explains:
    - MCP clients can ask before, or block, individual tools;
    - a Claude Code `settings.json` example that puts the create tool into
      `permissions.ask` (server name `kimai` in the example):
      ```json
      { "permissions": { "ask": ["mcp__kimai__create_timesheet_entry"] } }
      ```
    - that the server writes entries directly when it can infer project and activity,
      and asks via elicitation only otherwise – so the client permission above is the
      way to confirm every write;
    - that tool annotations (`readOnlyHint` etc.) are only hints the client may ignore;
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
  requests with `waitForRequests`, and answer each with `sendAndForget`: `accept` with
  content (e.g. `{"project":"12"}`), `decline` or `cancel`. Tests for rule 9 use a
  client without the capability. Unless an AC says otherwise, the client uses the
  latest stateful protocol version.
- **Stateless elicitation (MRTR)**: ACs marked *stateless* use an `McpAssured` client with
  protocol version `2026-07-28` that sends the client capabilities in each request's
  `_meta`. On an `input_required` result the test retries the same `tools/call` with
  `inputResponses` (`{"<key>": {"action": …, "content": …}}`) and the `requestState`
  echoed unchanged unless the AC says otherwise.
- **Architecture**: ArchUnit tests import the production classes
  (`de.openvalue.kimai.mcp..`, without test classes).

### MCP tool

| Tool | Arguments | Result |
|---|---|---|
| `create_timesheet_entry` | `date` (string, required), `begin` (string, required), `end` (string, required), `description` (string, optional), `project` (string, optional), `activity` (string, optional) | Text content (below) |

Tool annotations: `readOnlyHint: false`, `destructiveHint: false`,
`idempotentHint: false`. The tool description states that `project` and `activity` are
names (not IDs) to pass if known from the conversation, that the tool infers project and
activity and writes directly when it can, and that it asks the user only otherwise.

**Project prompt.** Message (lines separated by `\n`; description line shows `(none)` if
absent):

```
Which project should this entry be booked on?
Date: 2026-11-03
Time: 09:00-12:30 (3.5 h)
Description: Fix login bug
```

Requested schema: one required string property `project` with `oneOf` entries
`{"const": "<project ID>", "title": "<project title>"}` in the order of rule 4.

**Activity prompt.** Message:

```
Create this Kimai timesheet entry?
Date: 2026-11-03
Time: 09:00-12:30 (3.5 h)
Project: Website Relaunch (ACME)
Description: Fix login bug
Pick the activity and accept to create it.
```

Requested schema: one required string property `activity` with `oneOf` entries
`{"const": "<activity ID>", "title": "<activity name>"}` in the order of rule 4.

**Success result** (`isError: false`):

```
Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch (ACME)" (inferred from hint), activity "Development".
```

Format: `Created timesheet <id> on <date> <begin>-<end> (<duration> h), project "<project
title>"<marker>, activity "<activity name>"<marker>.` – `<marker>` is ` (inferred from
hint)`, ` (inferred from earlier entries)`, ` (only option)`, or empty if picked
(rule 4d).

**Input required** (stateless protocol versions only, rule 14b):

```json
{"resultType":"input_required",
 "inputRequests":{"project":{"method":"elicitation/create","params":{"mode":"form","message":"…","requestedSchema":{…}}}},
 "requestState":"<opaque>"}
```

**Not created** (`isError: false`, nothing written), for either prompt:

| Elicitation response | Text |
|---|---|
| `decline` | `Not created: the user declined the entry.` |
| `cancel`, timeout, elicitation failure or a value that wasn't offered | `Not created: the confirmation was cancelled.` |

### Outgoing calls

All with header `Authorization: Bearer {KIMAI_API_TOKEN}`. Timesheet responses are as in
spec 001; each timesheet also has `id`, `project` (project ID), `activity` (activity ID)
and `description` (string or `null`).

| Call | Details |
|---|---|
| `GET {KIMAI_URL}/api/timesheets` (overlap) | Query `begin={date-1}T00:00:00`, `end={date+1}T00:00:00`, `page=N`; all pages via `X-Total-Pages`. |
| `GET {KIMAI_URL}/api/timesheets` (recent) | Query exactly `end={now as yyyy-MM-ddTHH:mm:ss}`, `state=2` (stopped entries only), `orderBy=begin`, `order=DESC`, `size=10`, `page=1` – no `begin`; only this one page is read, `X-Total-Pages` is ignored. Returned timesheets that are running or end after now are ignored. Used for the project order (rule 4) and for history matches (rules 4a, 4b). |
| `GET {KIMAI_URL}/api/projects` | Query `visible=1`. JSON array of projects with `id`, `name`, `parentTitle` (customer name). |
| `GET {KIMAI_URL}/api/activities` | Query `project={inferred or picked project ID}`, `visible=1`. JSON array of activities with `id`, `name`. |
| `POST {KIMAI_URL}/api/timesheets` | Header `Content-Type: application/json`; body `{"begin":"2026-11-03T09:00:00","end":"2026-11-03T12:30:00","project":12,"activity":7,"description":"Fix login bug"}` – no other fields; `description` omitted if absent. Any 2xx counts as success; the response JSON contains the new `id`. |

### Errors

Errors are returned with `isError: true` and exactly this text:

| Situation | Message |
|---|---|
| A prompt is needed and the client has no elicitation capability | `The MCP client does not support elicitation, so the entry cannot be confirmed. Nothing was created.` |
| `KIMAI_URL` or `KIMAI_API_TOKEN` not set | `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.` |
| `date` not `YYYY-MM-DD` or not a real date | `Invalid date: expected YYYY-MM-DD.` |
| `begin` or `end` not `HH:mm` | `Invalid time: begin and end must be HH:mm.` |
| `end` not after `begin` | `Invalid time range: end must be after begin.` |
| `begin` or `end` skipped or repeated by a DST change | `Invalid time: <HH:mm> does not exist or is ambiguous on <date> because of a daylight saving time change.` |
| Outside the allowed period | `Entries can only be created from <period start> up to now.` – e.g. `Entries can only be created from 2026-11-01 up to now.` |
| No visible project | `No visible project found in Kimai. Nothing was created.` |
| No visible activity for the project | `No visible activity found in Kimai for project "<project name>". Nothing was created.` |
| Overlap | `Overlaps existing timesheet <id> (<yyyy-MM-dd HH:mm>-<HH:mm or yyyy-MM-dd HH:mm if on another day, or "running">). Nothing was created.` |
| `POST` answered 400, body parseable | `Kimai rejected the timesheet (HTTP 400): <messages>` – `<messages>` are all entries of the `errors` arrays in Kimai's form-error body (`errors.children.<field>.errors` as `<field>: <message>`, top-level `errors.errors` as `<message>`), joined with `; ` |
| `POST` answered 400, body not parseable or without messages | `Kimai rejected the timesheet (HTTP 400).` |
| Any Kimai call answered 401/403 | `Kimai rejected the API token (HTTP <status>).` |
| Kimai unreachable or other non-2xx | `Kimai request failed: <HTTP status or "unreachable">.` |

## Acceptance criteria

Unless stated otherwise: now is Wednesday 2026-11-18 10:00 in `Europe/Berlin`;
`kimai.url` and `kimai.api-token` (`secret-token`) are set; the MCP client declares the
elicitation capability; Kimai returns the projects
`[{"id":12,"name":"Website Relaunch","parentTitle":"ACME"},{"id":20,"name":"Accounting","parentTitle":"Internal"}]`,
for project 12 and for project 20 the activities
`[{"id":7,"name":"Development"},{"id":8,"name":"Meetings"}]`, no timesheets
(`X-Total-Pages: 1`) for both the overlap and the recent query, and answers the `POST`
with `200` and `{"id":4711, …}`. The call is `create_timesheet_entry` with
`date=2026-11-03`, `begin=09:00`, `end=12:30`, `description="Fix login bug"` and no
`project` or `activity` ("the default call"). "The user accepts" means: the project
prompt is accepted with `{"project":"12"}` and the activity prompt with
`{"activity":"7"}`. "History 12/7" means the recent query returns
`[{"id":2,"project":12,"activity":7,"description":"Fix login bug","begin":"2026-11-12T09:00:00+0100","end":"2026-11-12T10:00:00+0100"},{"id":1,"project":12,"activity":7,"description":"Fix login bug","begin":"2026-11-10T09:00:00+0100","end":"2026-11-10T10:00:00+0100"}]`.
All times are local.

### AC-1: Project prompt
- **Given** the defaults
- **When** the default call is made
- **Then** the client receives an elicitation request whose message is exactly `Which project should this entry be booked on?\nDate: 2026-11-03\nTime: 09:00-12:30 (3.5 h)\nDescription: Fix login bug` and whose schema has the required property `project` with exactly the entries `{"const":"20","title":"Accounting (Internal)"}` and `{"const":"12","title":"Website Relaunch (ACME)"}` in this order

### AC-2: Activity prompt shows the entry
- **Given** the defaults
- **When** the default call is made and the project prompt is accepted with `{"project":"12"}`
- **Then** Kimai receives `GET /api/activities` with `project=12` and `visible=1`, and the client receives a second elicitation request whose message is exactly `Create this Kimai timesheet entry?\nDate: 2026-11-03\nTime: 09:00-12:30 (3.5 h)\nProject: Website Relaunch (ACME)\nDescription: Fix login bug\nPick the activity and accept to create it.` and whose schema has the required property `activity` with exactly the entries `{"const":"7","title":"Development"}` and `{"const":"8","title":"Meetings"}` in this order

### AC-3: Accepted entry is written with exactly the expected body
- **Given** the defaults
- **When** the default call is made and the user accepts
- **Then** Kimai receives exactly one `POST /api/timesheets` with header `Authorization: Bearer secret-token` and JSON body `{"begin":"2026-11-03T09:00:00","end":"2026-11-03T12:30:00","project":12,"activity":7,"description":"Fix login bug"}`, and no `PUT`, `PATCH` or `DELETE`

### AC-4: Success result with picked values
- **Given** the defaults
- **When** the default call is made and the user accepts
- **Then** the result has `isError: false` and the text `Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch (ACME)", activity "Development".`

### AC-5: Decline at the project prompt writes nothing
- **Given** the defaults
- **When** the default call is made and the user declines the project prompt
- **Then** no further elicitation request is sent, Kimai receives no non-GET request, and the result has `isError: false` and the text `Not created: the user declined the entry.`

### AC-6: Decline at the activity prompt writes nothing
- **Given** the defaults
- **When** the default call is made, the project prompt is accepted with `{"project":"12"}` and the activity prompt is declined
- **Then** Kimai receives no non-GET request, and the result has `isError: false` and the text `Not created: the user declined the entry.`

### AC-7: Cancel writes nothing
- **Given** the defaults
- **When** the default call is made, the project prompt is accepted with `{"project":"12"}` and the activity prompt is cancelled
- **Then** Kimai receives no non-GET request, and the result has `isError: false` and the text `Not created: the confirmation was cancelled.`

### AC-8: A value that wasn't offered writes nothing
- **Given** the defaults
- **When** the default call is made, the project prompt is accepted with `{"project":"12"}` and the activity prompt is accepted with `{"activity":"99"}`
- **Then** Kimai receives no non-GET request, and the result has `isError: false` and the text `Not created: the confirmation was cancelled.`

### AC-9: Recently used projects come first
- **Given** Kimai returns the projects `[{"id":12,"name":"Website Relaunch","parentTitle":"ACME"},{"id":20,"name":"Accounting","parentTitle":"Internal"},{"id":30,"name":"Zoo App","parentTitle":"Beta"},{"id":40,"name":"Backoffice","parentTitle":"Internal"}]`, and for the recent query the timesheets `[{"id":2,"project":20,"activity":7,"description":null,"begin":"2026-11-12T09:00:00+0100","end":"2026-11-12T10:00:00+0100"},{"id":1,"project":30,"activity":7,"description":null,"begin":"2026-10-20T09:00:00+0200","end":"2026-10-20T10:00:00+0200"}]`
- **When** the default call is made
- **Then** the `oneOf` entries of the project prompt have the `const` values `20`, `30`, `40`, `12` in this order

### AC-10: Same project name for two customers
- **Given** Kimai returns the projects `[{"id":13,"name":"Website Relaunch","parentTitle":"Globex"},{"id":12,"name":"Website Relaunch","parentTitle":"ACME"}]`
- **When** the default call is made
- **Then** the `oneOf` entries of the project prompt are `{"const":"12","title":"Website Relaunch (ACME)"}` and `{"const":"13","title":"Website Relaunch (Globex)"}` in this order

### AC-11: Activities are sorted by name
- **Given** Kimai returns for project 12 the activities `[{"id":9,"name":"meetings"},{"id":7,"name":"Development"}]`
- **When** the default call is made and the project prompt is accepted with `{"project":"12"}`
- **Then** the `oneOf` entries of the activity prompt have the `const` values `7`, `9` in this order

### AC-12: No visible project
- **Given** Kimai returns the projects `[]`
- **When** the default call is made
- **Then** the result has `isError: true` with `No visible project found in Kimai. Nothing was created.`, no elicitation request is sent and Kimai receives no non-GET request

### AC-13: No visible activity
- **Given** Kimai returns for project 12 the activities `[]`
- **When** the default call is made and the project prompt is accepted with `{"project":"12"}`
- **Then** the result has `isError: true` with `No visible activity found in Kimai for project "Website Relaunch". Nothing was created.` and Kimai receives no non-GET request

### AC-14: Client without elicitation fails closed when a prompt is needed
- **Given** the MCP client does not declare the elicitation capability
- **When** the default call is made
- **Then** the result has `isError: true` with the text `The MCP client does not support elicitation, so the entry cannot be confirmed. Nothing was created.`, and Kimai receives no non-GET request

### AC-15: Missing description
- **Given** the defaults
- **When** the default call is made with `description` omitted and the user accepts
- **Then** the activity prompt's message contains the line `Description: (none)` and the `POST` body is exactly `{"begin":"2026-11-03T09:00:00","end":"2026-11-03T12:30:00","project":12,"activity":7}`

### AC-16: Blank description is treated as absent
- **Given** the defaults
- **When** the default call is made with `description="   "` and the user accepts
- **Then** the `POST` body contains no `description` field

### AC-17: Duration rounding
- **Given** the defaults
- **When** the call is made with `begin=09:00`, `end=09:20`
- **Then** the project prompt's message contains the line `Time: 09:00-09:20 (0.33 h)`

### AC-18: Whole hours shown with one decimal
- **Given** the defaults
- **When** the call is made with `begin=09:00`, `end=12:00` and the user accepts
- **Then** the result text is `Created timesheet 4711 on 2026-11-03 09:00-12:00 (3.0 h), project "Website Relaunch (ACME)", activity "Development".`

### AC-19: End not after begin
- **Given** the defaults
- **When** the call is made with `begin=12:00`, `end=12:00`
- **Then** the result has `isError: true` with `Invalid time range: end must be after begin.`, no elicitation request is sent and Kimai receives no request

### AC-20: Invalid date format
- **Given** the defaults
- **When** the call is made with `date=03.11.2026`
- **Then** the result has `isError: true` with `Invalid date: expected YYYY-MM-DD.` and Kimai receives no request

### AC-21: Invalid time format
- **Given** the defaults
- **When** the call is made with `begin=9`
- **Then** the result has `isError: true` with `Invalid time: begin and end must be HH:mm.` and Kimai receives no request

### AC-22: Date in a previous month is rejected
- **Given** the defaults
- **When** the call is made with `date=2026-10-31`
- **Then** the result has `isError: true` with `Entries can only be created from 2026-11-01 up to now.` and Kimai receives no request

### AC-23: Future date is rejected
- **Given** the defaults
- **When** the call is made with `date=2026-11-19`
- **Then** the result has `isError: true` with `Entries can only be created from 2026-11-01 up to now.` and Kimai receives no request

### AC-24: Today with end in the future is rejected
- **Given** the defaults
- **When** the call is made with `date=2026-11-18`, `begin=09:00`, `end=10:30`
- **Then** the result has `isError: true` with `Entries can only be created from 2026-11-01 up to now.` and Kimai receives no request

### AC-25: Today ending exactly now is allowed
- **Given** the defaults
- **When** the call is made with `date=2026-11-18`, `begin=08:00`, `end=10:00` and the user accepts
- **Then** Kimai receives one `POST` with `"begin":"2026-11-18T08:00:00"` and `"end":"2026-11-18T10:00:00"`

### AC-26: First of the month is allowed
- **Given** the defaults
- **When** the call is made with `date=2026-11-01` and the user accepts
- **Then** Kimai receives one `POST /api/timesheets`

### AC-27: Overlap check queries the surrounding days
- **Given** the defaults
- **When** the default call is made
- **Then** Kimai receives `GET /api/timesheets` with query parameters `begin=2026-11-02T00:00:00` and `end=2026-11-04T00:00:00`

### AC-28: Overlapping entry is rejected
- **Given** Kimai returns for the overlap query the timesheet `{"id":500,"project":12,"begin":"2026-11-03T11:00:00+0100","end":"2026-11-03T13:00:00+0100"}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 500 (2026-11-03 11:00-13:00). Nothing was created.`, no elicitation request is sent and Kimai receives no non-GET request

### AC-29: Touching entry is not an overlap
- **Given** Kimai returns for the overlap query the timesheet `{"id":501,"project":12,"begin":"2026-11-03T12:30:00+0100","end":"2026-11-03T14:00:00+0100"}`
- **When** the default call is made and the user accepts
- **Then** Kimai receives one `POST /api/timesheets`

### AC-30: Entry from the previous evening overlapping is rejected
- **Given** Kimai returns for the overlap query the timesheet `{"id":502,"project":12,"begin":"2026-11-02T22:00:00+0100","end":"2026-11-03T09:30:00+0100"}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 502 (2026-11-02 22:00-2026-11-03 09:30). Nothing was created.`

### AC-31: Running entry overlapping is rejected
- **Given** Kimai returns for the overlap query the timesheet `{"id":503,"project":12,"begin":"2026-11-03T08:00:00+0100","end":null}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 503 (2026-11-03 08:00-running). Nothing was created.`

### AC-32: Earliest overlapping entry is named
- **Given** Kimai returns for the overlap query the timesheets `{"id":601,"project":12,"begin":"2026-11-03T11:00:00+0100","end":"2026-11-03T12:00:00+0100"}` and `{"id":600,"project":12,"begin":"2026-11-03T10:00:00+0100","end":"2026-11-03T10:30:00+0100"}`
- **When** the default call is made
- **Then** the error text is `Overlaps existing timesheet 600 (2026-11-03 10:00-10:30). Nothing was created.`

### AC-33: Overlap check reads all pages
- **Given** Kimai answers the overlap query's `page=1` with `X-Total-Pages: 2` and no timesheets, and `page=2` with the timesheet `{"id":504,"project":12,"begin":"2026-11-03T10:00:00+0100","end":"2026-11-03T11:00:00+0100"}`
- **When** the default call is made
- **Then** the result has `isError: true` with `Overlaps existing timesheet 504 (2026-11-03 10:00-11:00). Nothing was created.`

### AC-34: Kimai validation error is passed through
- **Given** Kimai answers the `POST` with 400 and body `{"code":400,"message":"Validation Failed","errors":{"children":{"activity":{"errors":["This activity is not allowed for the project."]}}}}`
- **When** the default call is made and the user accepts
- **Then** the result has `isError: true` with `Kimai rejected the timesheet (HTTP 400): activity: This activity is not allowed for the project.`

### AC-35: Unparseable 400 body
- **Given** Kimai answers the `POST` with 400 and body `oops`
- **When** the default call is made and the user accepts
- **Then** the result has `isError: true` with `Kimai rejected the timesheet (HTTP 400).`

### AC-36: Server error on POST is not retried
- **Given** Kimai answers the `POST` with 503
- **When** the default call is made and the user accepts
- **Then** the result has `isError: true` with `Kimai request failed: HTTP 503.` and Kimai received exactly one `POST`

### AC-37: Rejected token does not leak
- **Given** Kimai answers `GET /api/projects` with 401
- **When** the default call is made
- **Then** the result has `isError: true` with `Kimai rejected the API token (HTTP 401).` and the text does not contain `secret-token`

### AC-38: Missing configuration
- **Given** `KIMAI_API_TOKEN` is not set
- **When** the default call is made
- **Then** the result has `isError: true` with `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.` and no elicitation request is sent

### AC-39: Tool annotations and arguments
- **When** the client lists the tools
- **Then** `create_timesheet_entry` has the annotations `readOnlyHint: false`, `destructiveHint: false` and `idempotentHint: false`, and exactly the arguments `date`, `begin`, `end`, `description`, `project` and `activity`

### AC-40: Read-only tool only reads
- **Given** the setup of spec 001's AC-2 (timesheets on 2026-11-03)
- **When** `summarize_current_month_gaps` is called
- **Then** every request Kimai receives uses the method `GET`

### AC-41: Only the write client sends non-GET requests
- **Given** the production classes
- **When** the ArchUnit rules are evaluated
- **Then** no class other than `KimaiWriteClient` calls `java.net.http.HttpRequest.Builder#POST`, `#PUT`, `#DELETE` or `#method`, and no production class uses `java.net.HttpURLConnection`

### AC-42: Write client is only used by the create tool
- **Given** the production classes
- **When** the ArchUnit rules are evaluated
- **Then** no class other than `CreateTimesheetEntryTool` depends on `KimaiWriteClient`; in particular `CurrentMonthGapsTool` does not

### AC-43: Write client has a narrow interface
- **Given** the production classes
- **When** the ArchUnit rules are evaluated
- **Then** `KimaiWriteClient`'s only public method (besides those inherited from `Object`) is `createTimesheet`, with exactly the parameter types `LocalDateTime` (begin), `LocalDateTime` (end), `long` (project ID), `long` (activity ID), `Optional<String>` (description)

### AC-44: README documents client permissions
- **Given** the repository
- **When** `README.md` is read
- **Then** it contains a section `## Client permissions` that contains `"ask"` and `mcp__kimai__create_timesheet_entry` in a `json` code block, and mentions that tool annotations are hints the client may ignore

### AC-45: Time skipped by the DST start is rejected
- **Given** now is Monday 2027-03-29 10:00
- **When** the call is made with `date=2027-03-28`, `begin=02:30`, `end=04:00`
- **Then** the result has `isError: true` with `Invalid time: 02:30 does not exist or is ambiguous on 2027-03-28 because of a daylight saving time change.` and Kimai receives no request

### AC-46: Time repeated by the DST end is rejected
- **Given** now is Monday 2026-10-26 10:00
- **When** the call is made with `date=2026-10-25`, `begin=01:00`, `end=02:30`
- **Then** the result has `isError: true` with `Invalid time: 02:30 does not exist or is ambiguous on 2026-10-25 because of a daylight saving time change.` and Kimai receives no request

### AC-47: Entry spanning the DST end counts real elapsed time
- **Given** now is Monday 2026-10-26 10:00 and Kimai returns no timesheets
- **When** the call is made with `date=2026-10-25`, `begin=01:00`, `end=04:00`
- **Then** the project prompt's message contains the line `Time: 01:00-04:00 (4.0 h)`

### AC-48: Stateless – first round asks for the project
- **Given** the defaults, stateless
- **When** the default call is made
- **Then** the client receives no `elicitation/create` request; the result has `resultType: "input_required"`, a non-empty `requestState`, and exactly one input request under the key `project` with `method: "elicitation/create"`, the message of AC-1 and the `oneOf` entries of AC-1; Kimai receives no non-GET request

### AC-49: Stateless – project answer leads to the activity prompt
- **Given** the defaults, stateless
- **When** the default call is made and retried with `inputResponses.project` = accept `{"project":"12"}`
- **Then** the result has `resultType: "input_required"` and exactly one input request under the key `activity` with the message of AC-2 and the `oneOf` entries of AC-2; Kimai receives no non-GET request

### AC-50: Stateless – accepted entry is written
- **Given** the defaults, stateless
- **When** the default call is made and the user accepts both prompts over the rounds
- **Then** Kimai receives exactly one `POST /api/timesheets` with the body of AC-3, and the last round's result is the success result of AC-4

### AC-51: Stateless – decline at the project prompt writes nothing
- **Given** the defaults, stateless
- **When** the default call is made and retried with `inputResponses.project` = decline
- **Then** the result has `isError: false` and the text `Not created: the user declined the entry.`, and Kimai receives no non-GET request

### AC-52: Stateless – cancel at the activity prompt writes nothing
- **Given** the defaults, stateless
- **When** the project prompt is accepted with `{"project":"12"}` and the activity prompt is cancelled
- **Then** the result has `isError: false` and the text `Not created: the confirmation was cancelled.`, and Kimai receives no non-GET request

### AC-53: Stateless – changed arguments invalidate the request state
- **Given** the defaults, stateless
- **When** the project prompt is accepted with `{"project":"12"}`, and the activity answer accept `{"activity":"7"}` is sent with the echoed `requestState` but with `end=12:00`
- **Then** the result has `isError: false` and the text `Not created: the confirmation was cancelled.`, and Kimai receives no non-GET request

### AC-54: Stateless – tampered request state writes nothing
- **Given** the defaults, stateless
- **When** the default call is retried with `requestState` = `forged` and `inputResponses.activity` = accept `{"activity":"7"}`
- **Then** the result has `isError: false` and the text `Not created: the confirmation was cancelled.`, and Kimai receives no non-GET request

### AC-55: Stateless – missing answer writes nothing
- **Given** the defaults, stateless
- **When** the project prompt is accepted with `{"project":"12"}`, and the next round echoes the `requestState` with empty `inputResponses`
- **Then** the result has `isError: false` and the text `Not created: the confirmation was cancelled.`, and Kimai receives no non-GET request

### AC-56: Stateless – overlap appearing between rounds writes nothing
- **Given** the defaults, stateless
- **When** the project prompt is accepted with `{"project":"12"}`, then Kimai starts returning for the overlap query the timesheet of AC-28, and the activity prompt is accepted with `{"activity":"7"}`
- **Then** the result has `isError: true` with the overlap error of AC-28, and Kimai receives no non-GET request

### AC-57: Stateless – client without elicitation fails closed when a prompt is needed
- **Given** stateless, and the client does not declare the elicitation capability
- **When** the default call is made
- **Then** the result has `isError: true` with the text of AC-14, and Kimai receives no non-GET request

### AC-58: Project inferred from a hint skips the project prompt
- **Given** the defaults
- **When** the default call is made with `project="relaunch"`
- **Then** the first elicitation request the client receives is the activity prompt with the message of AC-2

### AC-59: Inferred project and picked activity are reported
- **Given** the defaults
- **When** the default call is made with `project="relaunch"` and the activity prompt is accepted with `{"activity":"7"}`
- **Then** Kimai receives one `POST` with the body of AC-3, and the result text is `Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch (ACME)" (inferred from hint), activity "Development".`

### AC-60: Both inferred from hints are written without a prompt
- **Given** the defaults
- **When** the default call is made with `project="Website Relaunch"` and `activity="development"`
- **Then** no elicitation request is sent, Kimai receives one `POST` with the body of AC-3, and the result text is `Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch (ACME)" (inferred from hint), activity "Development" (inferred from hint).`

### AC-61: Project hint matching the customer
- **Given** the defaults
- **When** the default call is made with `project="acme"` and `activity="development"`
- **Then** no elicitation request is sent and Kimai receives one `POST` with `"project":12`

### AC-62: Exact name match wins over substring matches
- **Given** Kimai returns for project 12 the activities `[{"id":7,"name":"Development"},{"id":9,"name":"Development Support"}]`
- **When** the default call is made with `project="relaunch"` and `activity="Development"`
- **Then** no elicitation request is sent and Kimai receives one `POST` with `"activity":7`

### AC-63: Ambiguous project hint leads to the project prompt
- **Given** Kimai returns the projects of AC-10
- **When** the default call is made with `project="website"`
- **Then** the client receives the project prompt with the `oneOf` entries of AC-10

### AC-64: Project and activity inferred from earlier entries
- **Given** history 12/7
- **When** the default call is made
- **Then** no elicitation request is sent, Kimai receives one `POST` with the body of AC-3, and the result text is `Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch (ACME)" (inferred from earlier entries), activity "Development" (inferred from earlier entries).`

### AC-65: History matching ignores case and surrounding blanks
- **Given** history 12/7
- **When** the default call is made with `description=" FIX LOGIN BUG "`
- **Then** no elicitation request is sent and Kimai receives one `POST /api/timesheets`

### AC-66: Disagreeing history infers only the project
- **Given** the recent query returns `[{"id":1,"project":12,"activity":7,"description":"Fix login bug","begin":"2026-11-10T09:00:00+0100","end":"2026-11-10T10:00:00+0100"},{"id":2,"project":12,"activity":8,"description":"Fix login bug","begin":"2026-11-12T09:00:00+0100","end":"2026-11-12T10:00:00+0100"}]`
- **When** the default call is made
- **Then** the first elicitation request the client receives is the activity prompt with the message of AC-2

### AC-67: Unmatched hint falls back to earlier entries
- **Given** history 12/7
- **When** the default call is made with `project="Foo"`
- **Then** no elicitation request is sent, and the result text contains `project "Website Relaunch (ACME)" (inferred from earlier entries)`

### AC-68: Hint wins over earlier entries, and history of other projects is ignored
- **Given** history 12/7
- **When** the default call is made with `project="accounting"`
- **Then** the first elicitation request the client receives is the activity prompt, whose message contains the line `Project: Accounting (Internal)`

### AC-69: History pointing to an invisible project is not used
- **Given** the recent query returns `[{"id":1,"project":99,"activity":7,"description":"Fix login bug","begin":"2026-11-10T09:00:00+0100","end":"2026-11-10T10:00:00+0100"}]`
- **When** the default call is made
- **Then** the client receives the project prompt with the `oneOf` entries of AC-1

### AC-70: No history inference without description
- **Given** the recent query returns `[{"id":1,"project":12,"activity":7,"description":null,"begin":"2026-11-10T09:00:00+0100","end":"2026-11-10T10:00:00+0100"}]`
- **When** the default call is made with `description` omitted
- **Then** the client receives the project prompt

### AC-71: Single visible project is inferred
- **Given** Kimai returns the projects `[{"id":12,"name":"Website Relaunch","parentTitle":"ACME"}]`
- **When** the default call is made
- **Then** the first elicitation request the client receives is the activity prompt with the message of AC-2

### AC-72: Single visible activity after a picked project is written directly
- **Given** Kimai returns for project 12 the activities `[{"id":7,"name":"Development"}]`
- **When** the default call is made and the project prompt is accepted with `{"project":"12"}`
- **Then** no second elicitation request is sent, Kimai receives one `POST` with the body of AC-3, and the result text is `Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project "Website Relaunch (ACME)", activity "Development" (only option).`

### AC-73: Fully inferred entry needs no elicitation capability
- **Given** the MCP client does not declare the elicitation capability
- **When** the default call is made with `project="relaunch"` and `activity="development"`
- **Then** Kimai receives one `POST` with the body of AC-3, and the result has `isError: false`

### AC-74: Stateless – fully inferred entry is written in the first round
- **Given** the defaults, stateless
- **When** the default call is made with `project="relaunch"` and `activity="development"`
- **Then** the result is not `input_required`, Kimai receives one `POST` with the body of AC-3, and the result text is the one of AC-60

### AC-75: Stateless – inferred project leads directly to the activity prompt
- **Given** the defaults, stateless
- **When** the default call is made with `project="relaunch"`
- **Then** the first round's result has `resultType: "input_required"` and exactly one input request under the key `activity` with the message of AC-2; Kimai receives no non-GET request

### AC-76: Stateless – activity inferred after the project answer is written in that round
- **Given** stateless, and Kimai returns for project 12 the activities `[{"id":7,"name":"Development"}]`
- **When** the default call is made and retried with `inputResponses.project` = accept `{"project":"12"}`
- **Then** that round's result is the success text of AC-72, and Kimai receives exactly one `POST` with the body of AC-3

### AC-77: Stateless – inferred project is reported after the activity answer
- **Given** the defaults, stateless
- **When** the default call is made with `project="relaunch"` and retried with `inputResponses.activity` = accept `{"activity":"7"}`
- **Then** the result text is the one of AC-59, and Kimai receives exactly one `POST` with the body of AC-3

### AC-78: Recent query asks for the 10 latest timesheets
- **Given** the defaults
- **When** the default call is made
- **Then** Kimai receives a `GET /api/timesheets` whose query parameters are exactly `end=2026-11-18T10:00:00`, `state=2`, `orderBy=begin`, `order=DESC`, `size=10` and `page=1`

### AC-79: Last day of the previous month is allowed in the grace window
- **Given** now is Wednesday 2026-12-02 10:00
- **When** the call is made with `date=2026-11-30` and the user accepts
- **Then** Kimai receives one `POST` with `"begin":"2026-11-30T09:00:00"` and `"end":"2026-11-30T12:30:00"`

### AC-80: Third-to-last day of the previous month is allowed on the 3rd
- **Given** now is Thursday 2026-12-03 10:00
- **When** the call is made with `date=2026-11-28` and the user accepts
- **Then** Kimai receives one `POST /api/timesheets`

### AC-81: Earlier days of the previous month are rejected in the grace window
- **Given** now is Wednesday 2026-12-02 10:00
- **When** the call is made with `date=2026-11-27`
- **Then** the result has `isError: true` with `Entries can only be created from 2026-11-28 up to now.` and Kimai receives no request

### AC-82: Previous month is rejected after the grace window
- **Given** now is Friday 2026-12-04 08:00
- **When** the call is made with `date=2026-11-30`
- **Then** the result has `isError: true` with `Entries can only be created from 2026-12-01 up to now.` and Kimai receives no request

### AC-83: Grace window in a leap-year February
- **Given** now is Wednesday 2028-03-01 10:00
- **When** the call is made with `date=2028-02-27` and the user accepts
- **Then** Kimai receives one `POST` with `"begin":"2028-02-27T09:00:00"`

### AC-84: Grace window in a common-year February
- **Given** now is Monday 2027-03-01 10:00
- **When** the call is made with `date=2027-02-25`
- **Then** the result has `isError: true` with `Entries can only be created from 2027-02-26 up to now.` and Kimai receives no request

### AC-85: Earlier entries from the previous month are used for inference
- **Given** now is Tuesday 2026-12-01 10:00 and history 12/7 (entries on 2026-11-10 and 2026-11-12)
- **When** the call is made with `date=2026-12-01`, `begin=08:00`, `end=09:00`, `description="Fix login bug"`
- **Then** no elicitation request is sent, Kimai receives one `POST` with `"project":12` and `"activity":7`, and the result text is `Created timesheet 4711 on 2026-12-01 08:00-09:00 (1.0 h), project "Website Relaunch (ACME)" (inferred from earlier entries), activity "Development" (inferred from earlier entries).`

### AC-86: Entries ending after now are ignored for inference
- **Given** the recent query returns `[{"id":3,"project":20,"activity":8,"description":"Fix login bug","begin":"2026-11-18T09:00:00+0100","end":"2026-11-18T11:00:00+0100"}]` followed by the two timesheets of history 12/7
- **When** the default call is made
- **Then** no elicitation request is sent, Kimai receives one `POST` with the body of AC-3, and the result text is the one of AC-64

### AC-87: Running entries are ignored for inference
- **Given** the recent query returns `[{"id":4,"project":20,"activity":8,"description":"Fix login bug","begin":"2026-11-18T08:00:00+0100","end":null}]` followed by the two timesheets of history 12/7
- **When** the default call is made
- **Then** no elicitation request is sent, Kimai receives one `POST` with the body of AC-3, and the result text is the one of AC-64

### AC-88: Entries ending after now don't affect the project order
- **Given** Kimai returns the projects of AC-9, and the recent query returns `[{"id":3,"project":40,"activity":7,"description":null,"begin":"2026-11-18T09:00:00+0100","end":"2026-11-18T11:00:00+0100"},{"id":2,"project":20,"activity":7,"description":null,"begin":"2026-11-12T09:00:00+0100","end":"2026-11-12T10:00:00+0100"}]`
- **When** the default call is made
- **Then** the `oneOf` entries of the project prompt have the `const` values `20`, `40`, `12`, `30` in this order

## Out of scope

- Updating, deleting, restarting or stopping timesheets; starting timers.
- Creating several entries per call, or entries for other users.
- Entries crossing midnight; entries before the allowed period or in the future; a grace
  window counted in working days or a configurable grace window.
- Passing project or activity as IDs; fuzzy or typo-tolerant matching of hints; a
  separate tool that lists projects or activities.
- Inferring from timesheets other than the 10 recent ones, from similar (not equal)
  descriptions, or by majority when earlier entries disagree.
- A confirmation prompt for entries whose project and activity are both inferred.
- Hidden (invisible) projects and activities.
- Tags, rates, billable flags, fixed rates, `exported` or any other timesheet field.
- Confirmation channels other than MCP elicitation; bypassing prompts via config.
- Converting between the adapter's time zone and a differing Kimai user time zone.

## Open questions

## Decisions

- **2026-11-29 – Project and activity are picked, not passed.** Manual testing showed
  that passing Kimai IDs is impractical. The tool no longer takes `projectId` and
  `activityId`; the user picks both from lists in two prompts, and accepting the activity
  prompt is the confirmation. No name matching: the user always picks, even from a single
  option. Projects the user booked on this month come first; hidden projects and
  activities are not offered. *(Partly superseded by the next-but-one entry.)*
- **2026-11-29 – Prompts also work with stateless protocol versions (MRTR).** Manual
  testing with Claude Code showed that it negotiates protocol version `2026-07-28`, where
  the server can't send `elicitation/create` during a call; every call ended as
  "cancelled" without the user seeing a prompt. With stateless versions the tool now
  asks via `input_required` results (rules 14b–14f); stateful versions keep the
  server-initiated prompts. Elicitation failures are logged (rule 14a) so such a case is
  visible. Approved as an exception by the project owner in the agent session.
- **2026-11-29 – Project and activity are inferred first and written directly.** Picking
  project and activity in two prompts for every entry was too cumbersome. The tool now
  takes optional name hints (`project`, `activity`) and infers each value from the hint
  (exact name first, then unique substring), from this month's entries with the same
  description (only if they all agree), or because it's the only option. Inferred values
  are written without confirmation and reported with their reason in the result; only
  what can't be inferred is asked as before. The elicitation capability is therefore only
  required when a prompt is needed. The default test setup now has two projects and two
  activities so the existing prompt criteria still exercise the prompts.
- **2026-12-01 – Last three days of the previous month allowed at the start of a month;
  inference uses the 10 latest entries.** Manual testing showed that entries forgotten at
  the end of a month could not be booked once the new month had started. On the 1st–3rd
  of a month the allowed period now also covers the previous month's last three days, and
  the out-of-period error names the concrete start date. Because this month's timesheets
  are nearly empty at the start of a month, project order and history inference now use
  the token owner's 10 latest timesheets that have ended by now, regardless of month,
  instead of the month query. Running entries and entries ending after now are ignored,
  so entries booked ahead can't distort inference.
