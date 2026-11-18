---
id: 001
title: Summarize time-tracking gaps of the current month
status: approved
depends-on: []
---

# 001 – Summarize time-tracking gaps of the current month

## Goal

Users forget to record working time and only notice at the end of the month. An MCP tool
lists, for the Kimai user the API token belongs to, every workday since the 1st of the
current month on which less than the daily target was tracked, so an AI assistant can
point out the gaps and help fill them.

## Terms

- **Token owner**: the Kimai user the configured API token belongs to. Only their
  timesheets are evaluated.
- **Checked period**: from the 1st of the current month up to and including yesterday,
  in the adapter's local time zone. Today is never checked.
- **Workday**: a Monday to Friday in the checked period that is not a public holiday.
- **Public holiday**: a date returned by the holiday API (api-feiertage.de) for the
  configured German state.
- **Daily target**: the number of hours that should be tracked per workday. Default 8.
- **Tracked hours** (of a day): the sum of the parts of all finished timesheets of the
  token owner that fall on that local calendar day.
- **Gap**: a workday whose tracked hours are below the daily target.
- **Missing hours**: daily target minus tracked hours, for a gap.
- **Running entry**: a timesheet without an end (timer still running).

## Rules

1. The current date and time zone are taken only from the CDI bean of type
   `java.time.Clock` (instant and `getZone()`). In production that bean is
   `Clock.systemDefaultZone()`, i.e. the machine running the adapter.
2. The checked period starts on the 1st of the current month and ends yesterday. On the
   1st of a month the checked period is empty: no gaps, `to` is `null`, and neither
   Kimai nor the holiday API is called.
3. Only the token owner's timesheets are evaluated; the adapter does not pass a user
   filter to Kimai.
4. A timesheet that crosses local midnight is split at midnight: each day gets the part
   of the duration that lies on it. Parts outside the checked period are ignored. This
   includes timesheets that start before the 1st (e.g. 2026-10-31 22:00 to 2026-11-01
   02:00): only the part from the 1st 00:00 on counts. To receive them, the Kimai query
   starts one day before the 1st.
5. Running entries count with 0 hours. If at least one running entry is among the
   timesheets returned by Kimai, `runningEntry` is `true`, otherwise `false`.
6. Saturdays and Sundays are never gaps. Hours tracked on them are not counted towards
   any other day.
7. Public holidays are never gaps, regardless of the hours tracked on them. Every
   public holiday within the checked period that falls on Monday to Friday is listed in
   `holidays`, with date and name.
8. Public holidays are fetched from the holiday API for the year of the checked period
   and the configured state (`KIMAI_HOLIDAY_STATE`, default `nw`). Every entry in the
   response's `feiertage` list counts as a public holiday.
9. If the holiday API cannot be reached, answers with a non-2xx status, or does not
   answer with `"status": "success"`, the tool still returns a result: all Mondays to
   Fridays are treated as workdays, `holidays` is empty, and `warnings` contains exactly
   the message `Public holidays could not be determined; all weekdays were treated as workdays.`
10. A workday is a gap if its tracked hours are strictly less than the daily target. Days
    with tracked hours equal to or above the target are not listed.
11. Calculation is done on exact durations (seconds); hour values in the output are
    rounded half-up to 2 decimal places. `totalMissingHours` is the rounded sum of the
    exact missing durations.
12. `gaps` is sorted by date ascending; so is `holidays`.
13. The daily target comes from `KIMAI_DAILY_TARGET_HOURS` (decimal, e.g. `7.5`), default
    `8`. A value that is not a number, is ≤ 0 or > 24 makes the tool return an error.
14. All Kimai result pages are read; entries on later pages count like those on the
    first.
15. The API token is never part of tool output, error messages or logs.

## Interface

### Configuration

Values are read through MicroProfile Config under the keys below. Quarkus maps the
environment variables to these keys automatically, so users set the environment
variables.

| Environment variable | Config key | Required | Default | Meaning |
|---|---|---|---|---|
| `KIMAI_URL` | `kimai.url` | yes | – | Base URL of the Kimai instance, e.g. `https://kimai.example.com` |
| `KIMAI_API_TOKEN` | `kimai.api-token` | yes | – | Kimai 2 API token, sent as `Authorization: Bearer <token>` |
| `KIMAI_DAILY_TARGET_HOURS` | `kimai.daily-target-hours` | no | `8` | Daily target in hours |
| `KIMAI_HOLIDAY_STATE` | `kimai.holiday-state` | no | `nw` | German state code passed to the holiday API |
| `KIMAI_HOLIDAY_API_URL` | `kimai.holiday-api-url` | no | `https://get.api-feiertage.de` | Base URL of the holiday API (overridden in tests to point at WireMock) |

Values are validated when the tool is called, not at startup: a missing or invalid value
never prevents the adapter from starting; it makes the tool return the error listed
under *Errors*.

### Test hooks

- **Clock**: tests set "now" and the time zone per test by replacing the `Clock` bean,
  e.g. `QuarkusMock.installMockForType(Clock.fixed(instant, ZoneId.of("Europe/Berlin")), Clock.class)`.
  The production producer is therefore `@ApplicationScoped`. Acceptance tests use the
  time zone `Europe/Berlin`.
- **Configuration**: tests that need values other than the defaults below use one
  `QuarkusTestProfile` per configuration (`getConfigOverrides()`). Values are not changed
  while the application runs.
- **External APIs**: Kimai and the holiday API are stubbed with WireMock
  (`org.wiremock:wiremock-standalone`); the stub's base URLs are passed in as
  `kimai.url` and `kimai.holiday-api-url`.
- **Calling the tool**: tests call `summarize_current_month_gaps` over MCP with
  `McpAssured` (`quarkus-mcp-server-test`), using the streamable HTTP transport that is on
  the test classpath only (`quarkus-mcp-server-http`, test scope). They assert on
  `isError` and the text content of the tool result.

### MCP tool

| Tool | Arguments | Result |
|---|---|---|
| `summarize_current_month_gaps` | none | Text content containing a JSON object (below) |

```json
{
  "from": "2026-11-01",
  "to": "2026-11-17",
  "dailyTargetHours": 8.0,
  "totalMissingHours": 9.5,
  "gaps": [
    { "date": "2026-11-03", "trackedHours": 6.5, "missingHours": 1.5 },
    { "date": "2026-11-10", "trackedHours": 0.0, "missingHours": 8.0 }
  ],
  "holidays": [
    { "date": "2026-06-04", "name": "Fronleichnam" }
  ],
  "runningEntry": false,
  "warnings": []
}
```

### Outgoing calls

| Call | Details |
|---|---|
| `GET {KIMAI_URL}/api/timesheets` | Header `Authorization: Bearer {KIMAI_API_TOKEN}`; query `begin={day before the 1st}T00:00:00`, `end={today}T00:00:00`, `page=N`. Kimai returns a JSON array of timesheets (`begin`, `end` as ISO-8601 with offset, e.g. `2026-11-03T09:00:00+0100`; `end` is `null` for running entries) and the header `X-Total-Pages`. |
| `GET {KIMAI_HOLIDAY_API_URL}?years={year}&states={state}` | Response `{"status":"success","feiertage":[{"date":"2026-06-04","fname":"Fronleichnam", …}]}` |

### Errors

Errors are returned as an MCP tool result with `isError: true` and a text message:

| Situation | Message |
|---|---|
| `KIMAI_URL` or `KIMAI_API_TOKEN` not set | `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.` |
| Invalid `KIMAI_DAILY_TARGET_HOURS` | `Invalid KIMAI_DAILY_TARGET_HOURS: must be a number greater than 0 and at most 24.` |
| Kimai answers 401 or 403 | `Kimai rejected the API token (HTTP <status>).` |
| Kimai unreachable or any other non-2xx | `Kimai request failed: <HTTP status or "unreachable">.` |

## Acceptance criteria

Unless stated otherwise: today is Wednesday 2026-11-18 10:00 in `Europe/Berlin`, the
daily target is 8, the holiday state is not set, `kimai.url` and `kimai.api-token` are
set, the holiday API returns `{"status":"success","feiertage":[]}`, and Kimai returns a
single page (`X-Total-Pages: 1`). All times are local.

### AC-1: No entries – every workday is a gap
- **Given** Kimai returns no timesheets
- **When** `summarize_current_month_gaps` is called
- **Then** `from` is `2026-11-01`, `to` is `2026-11-17`, `gaps` contains the 12 dates 2026-11-02 to 11-06, 11-09 to 11-13, 11-16 and 11-17, each with `trackedHours` 0.0 and `missingHours` 8.0, and `totalMissingHours` is 96.0

### AC-2: Partially tracked day
- **Given** timesheets on 2026-11-03 from 09:00 to 12:00 and from 13:00 to 16:30
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-03","trackedHours":6.5,"missingHours":1.5}`

### AC-3: Day meeting or exceeding the target is not a gap
- **Given** a timesheet on 2026-11-04 from 08:00 to 16:00 and one on 2026-11-05 from 08:00 to 17:00
- **When** the tool is called
- **Then** neither `2026-11-04` nor `2026-11-05` appears in `gaps`

### AC-4: Weekends are ignored
- **Given** a timesheet on Saturday 2026-11-07 from 10:00 to 12:00
- **When** the tool is called
- **Then** neither `2026-11-07` nor `2026-11-08` appears in `gaps`, and `2026-11-06` and `2026-11-09` have `trackedHours` 0.0

### AC-5: Today is not checked
- **Given** a timesheet on 2026-11-18 from 08:00 to 09:00
- **When** the tool is called
- **Then** `to` is `2026-11-17` and `2026-11-18` does not appear in `gaps`

### AC-6: Entry crossing midnight is split
- **Given** a timesheet from 2026-11-03 22:00 to 2026-11-04 02:00 and one on 2026-11-04 from 08:00 to 14:00
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-03","trackedHours":2.0,"missingHours":6.0}` and `2026-11-04` does not appear in `gaps`

### AC-7: Running entry is ignored but reported
- **Given** a timesheet beginning 2026-11-17 09:00 with `end` `null`
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-17","trackedHours":0.0,"missingHours":8.0}` and `runningEntry` is `true`

### AC-8: No running entry
- **Given** only finished timesheets
- **When** the tool is called
- **Then** `runningEntry` is `false`

### AC-9: Public holiday is not a gap
- **Given** today is Wednesday 2026-06-10 10:00, Kimai returns no timesheets, and the holiday API returns `{"status":"success","feiertage":[{"date":"2026-06-04","fname":"Fronleichnam"}]}`
- **When** the tool is called
- **Then** `2026-06-04` does not appear in `gaps` and `holidays` is `[{"date":"2026-06-04","name":"Fronleichnam"}]`

### AC-10: Holiday API failure falls back to weekdays with warning
- **Given** today is Wednesday 2026-06-10 10:00, Kimai returns no timesheets, and the holiday API answers with HTTP 500
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-06-04","trackedHours":0.0,"missingHours":8.0}`, `holidays` is empty, and `warnings` is `["Public holidays could not be determined; all weekdays were treated as workdays."]`

### AC-11: Holiday API is queried for the default state
- **Given** `KIMAI_HOLIDAY_STATE` is not set
- **When** the tool is called
- **Then** the holiday API receives a request with `years=2026` and `states=nw`

### AC-12: Holiday API is queried for a configured state
- **Given** `KIMAI_HOLIDAY_STATE=by`
- **When** the tool is called
- **Then** the holiday API receives a request with `years=2026` and `states=by`

### AC-13: Configured daily target
- **Given** `KIMAI_DAILY_TARGET_HOURS=7.5`, a timesheet on 2026-11-03 from 09:00 to 16:00 and one on 2026-11-04 from 09:00 to 16:30
- **When** the tool is called
- **Then** `dailyTargetHours` is 7.5, `gaps` contains `{"date":"2026-11-03","trackedHours":7.0,"missingHours":0.5}`, and `2026-11-04` does not appear in `gaps`

### AC-14: Invalid daily target
- **Given** `KIMAI_DAILY_TARGET_HOURS=abc`
- **When** the tool is called
- **Then** the result has `isError: true` and the message `Invalid KIMAI_DAILY_TARGET_HOURS: must be a number greater than 0 and at most 24.`

### AC-15: Rounding
- **Given** a timesheet on 2026-11-03 from 09:00 to 09:20
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-03","trackedHours":0.33,"missingHours":7.67}`

### AC-16: All result pages are read
- **Given** Kimai answers `page=1` with `X-Total-Pages: 2` and a timesheet on 2026-11-03 from 08:00 to 16:00, and `page=2` with a timesheet on 2026-11-04 from 08:00 to 16:00
- **When** the tool is called
- **Then** neither `2026-11-03` nor `2026-11-04` appears in `gaps`

### AC-17: Kimai request carries token and period
- **Given** `KIMAI_API_TOKEN=secret-token`
- **When** the tool is called
- **Then** Kimai receives `GET /api/timesheets` with header `Authorization: Bearer secret-token` and query parameters `begin=2026-10-31T00:00:00` and `end=2026-11-18T00:00:00`

### AC-18: First day of the month
- **Given** today is Tuesday 2026-12-01 10:00
- **When** the tool is called
- **Then** `from` is `2026-12-01`, `to` is `null`, `gaps` is empty, `totalMissingHours` is 0.0, and neither Kimai nor the holiday API receives a request

### AC-19: Missing configuration
- **Given** `KIMAI_API_TOKEN` is not set
- **When** the tool is called
- **Then** the result has `isError: true` and the message `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.`

### AC-20: Rejected token does not leak
- **Given** `KIMAI_API_TOKEN=secret-token` and Kimai answers HTTP 401
- **When** the tool is called
- **Then** the result has `isError: true`, the message `Kimai rejected the API token (HTTP 401).`, and the text does not contain `secret-token`

### AC-21: Kimai server error
- **Given** Kimai answers HTTP 503
- **When** the tool is called
- **Then** the result has `isError: true` and the message `Kimai request failed: HTTP 503.`

### AC-22: Entry starting before the 1st is split
- **Given** today is Wednesday 2026-06-10 10:00 and Kimai returns a timesheet from 2026-05-31 22:00 to 2026-06-01 02:00
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-06-01","trackedHours":2.0,"missingHours":6.0}` and `2026-05-31` appears in neither `gaps` nor any other output

## Out of scope

- Booking public holidays (or anything else) into Kimai – planned as a separate spec.
- Months other than the current one; any tool arguments.
- Other users' timesheets.
- Vacation, sick leave, part-time schedules or per-weekday targets.
- Gaps within a day (untracked time between entries).
- Summaries by project, activity or customer.
- Legacy Kimai authentication (`X-AUTH-USER` / `X-AUTH-TOKEN`).
