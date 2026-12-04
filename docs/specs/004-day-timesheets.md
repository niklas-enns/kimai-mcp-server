---
id: 004
title: Get the timesheets of a specific day
status: approved
depends-on: [001, 002]
---

# 004 – Get the timesheets of a specific day

## Goal

The gap tools (specs 001, 003) only say how many hours are missing on a day, not what was
booked. Before filling a gap with `create_timesheet_entry` (spec 002), or just to review a
day, the AI assistant needs to see the token owner's entries of that day. A read-only MCP
tool lists all timesheets of one day with times, hours, project, activity and description.

## Terms

- **Token owner**, **Running entry**: as in spec 001.
- **Local time**, "now", "today": in the time zone of the `java.time.Clock` bean (spec
  001, rule 1).
- **Requested day**: the local calendar day given by the `date` argument, or today if it
  is absent. It spans from 00:00 of that day (inclusive) to 00:00 of the next day
  (exclusive), local time.
- **Project title**: as in spec 002, `<project name> (<customer name>)`.
- **Day part** (of an entry): the part of the entry's duration that lies within the
  requested day. For a running entry it is 0.

## Rules

1. The tool `get_day_timesheets` lists the token owner's timesheets of the requested day.
   It only reads: it sends only `GET` requests and does not depend on `KimaiWriteClient`
   (spec 002, rules 15–16).
2. `date` is optional and has the format `YYYY-MM-DD`. Missing, empty or blank-only means
   today. Any real date is allowed – past, today or future.
3. An entry belongs to the requested day if it overlaps it: it begins before the next
   day's 00:00 and ends after the requested day's 00:00 (half-open intervals). A running
   entry is treated as ending infinitely late. So an entry from 2026-11-03 22:00 to
   2026-11-04 02:00 is listed for both 2026-11-03 and 2026-11-04, while an entry ending
   exactly at 2026-11-04 00:00 is not listed for 2026-11-04.
4. Each listed entry shows its real `begin` and `end` (also if they lie on another day)
   as local date-time `yyyy-MM-ddTHH:mm`; `end` is `null` for a running entry.
5. Each entry's `hours` is its day part. `totalHours` is the sum of all day parts.
   Calculation is done on exact durations (seconds) as real elapsed time in the Clock zone
   (so DST changes count correctly); hour values are rounded half-up to 2 decimal places.
   `totalHours` is the rounded sum of the exact day parts.
6. Running entries are listed with `end` `null` and `hours` 0.0. `runningEntry` is `true`
   if at least one listed entry is running, otherwise `false`.
7. `project` is the project title, `activity` the activity name, `description` the
   description as returned by Kimai, or `null` if Kimai returns `null`.
8. Entries are sorted by `begin` ascending; ties by `id` ascending.
9. Only the token owner's timesheets are listed; the tool does not pass a user filter to
   Kimai. All Kimai result pages are read.
10. A day without entries is not an error: `entries` is empty, `totalHours` is 0.0.
11. The API token is never part of tool output, error messages or logs.
12. The tool processes a call in this order and stops at the first failing step:
    configuration (`KIMAI_URL`, `KIMAI_API_TOKEN`), `date` validation, Kimai query.

## Interface

### Configuration

Same keys as spec 001: `KIMAI_URL` (`kimai.url`) and `KIMAI_API_TOKEN`
(`kimai.api-token`), validated per call. No new configuration. The daily target and
holiday settings are not used.

### Test hooks

As in spec 001: `Clock` replaced via `QuarkusMock` (`Europe/Berlin`), Kimai stubbed with
WireMock, the tool called via `McpAssured` over streamable HTTP, assertions on `isError`
and the text content.

### MCP tool

| Tool | Arguments | Result |
|---|---|---|
| `get_day_timesheets` | `date` (string, optional, `YYYY-MM-DD`; default today) | Text content containing a JSON object (below) |

Tool annotations: `readOnlyHint: true`. The tool description states that it lists the
token owner's timesheets of one day and that `date` defaults to today.

```json
{
  "date": "2026-11-04",
  "totalHours": 8.5,
  "runningEntry": false,
  "entries": [
    { "id": 500, "begin": "2026-11-03T22:00", "end": "2026-11-04T02:00", "hours": 2.0,
      "project": "Website Relaunch (ACME)", "activity": "Development", "description": "Night deploy" },
    { "id": 501, "begin": "2026-11-04T09:00", "end": "2026-11-04T15:30", "hours": 6.5,
      "project": "Accounting (Internal)", "activity": "Meetings", "description": null }
  ]
}
```

`date` is the requested day as `YYYY-MM-DD`.

### Outgoing calls

| Call | Details |
|---|---|
| `GET {KIMAI_URL}/api/timesheets` | Header `Authorization: Bearer {KIMAI_API_TOKEN}`; query `begin={requested day - 1}T00:00:00`, `end={requested day + 1}T00:00:00`, `full=true`, `page=N`; all pages via `X-Total-Pages`. Kimai returns a JSON array of timesheets with `id`, `begin`, `end` (ISO-8601 with offset, e.g. `2026-11-03T09:00:00+0100`; `end` is `null` for running entries), `description` (string or `null`), `project` as object `{"id":12,"name":"Website Relaunch","customer":{"id":1,"name":"ACME"}}` and `activity` as object `{"id":7,"name":"Development"}`. Returned timesheets that don't overlap the requested day (rule 3) are ignored. |

### Errors

Errors are returned with `isError: true` and exactly this text:

| Situation | Message |
|---|---|
| `KIMAI_URL` or `KIMAI_API_TOKEN` not set | `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.` |
| `date` not `YYYY-MM-DD` or not a real date | `Invalid date: expected YYYY-MM-DD.` |
| Kimai answers 401 or 403 | `Kimai rejected the API token (HTTP <status>).` |
| Kimai unreachable or any other non-2xx | `Kimai request failed: <HTTP status or "unreachable">.` |

## Acceptance criteria

Unless stated otherwise: now is Wednesday 2026-11-18 10:00 in `Europe/Berlin`;
`kimai.url` and `kimai.api-token` (`secret-token`) are set; Kimai returns a single page
(`X-Total-Pages: 1`). "P12" means the project object
`{"id":12,"name":"Website Relaunch","customer":{"id":1,"name":"ACME"}}`, "P20" means
`{"id":20,"name":"Accounting","customer":{"id":2,"name":"Internal"}}`, "A7" means
`{"id":7,"name":"Development"}` and "A8" means `{"id":8,"name":"Meetings"}`. Unless
stated otherwise, timesheets have project P12, activity A7 and description `null`. The
call is `get_day_timesheets`. All times are local.

### AC-1: Entries of a past day
- **Given** Kimai returns `{"id":501,"begin":"2026-11-03T13:00:00+0100","end":"2026-11-03T16:30:00+0100","project":P20,"activity":A8,"description":null}` and `{"id":500,"begin":"2026-11-03T09:00:00+0100","end":"2026-11-03T12:00:00+0100","project":P12,"activity":A7,"description":"Fix login bug"}`
- **When** the tool is called with `date=2026-11-03`
- **Then** the result has `isError: false`, `date` is `2026-11-03`, `totalHours` is 6.5, `runningEntry` is `false`, and `entries` is exactly `[{"id":500,"begin":"2026-11-03T09:00","end":"2026-11-03T12:00","hours":3.0,"project":"Website Relaunch (ACME)","activity":"Development","description":"Fix login bug"},{"id":501,"begin":"2026-11-03T13:00","end":"2026-11-03T16:30","hours":3.5,"project":"Accounting (Internal)","activity":"Meetings","description":null}]`

### AC-2: Kimai request carries token, surrounding days and full flag
- **Given** Kimai returns no timesheets
- **When** the tool is called with `date=2026-11-03`
- **Then** Kimai receives `GET /api/timesheets` with header `Authorization: Bearer secret-token` and query parameters `begin=2026-11-02T00:00:00`, `end=2026-11-04T00:00:00` and `full=true`

### AC-3: Date defaults to today
- **Given** Kimai returns no timesheets
- **When** the tool is called without `date`
- **Then** `date` is `2026-11-18`, and Kimai receives `GET /api/timesheets` with `begin=2026-11-17T00:00:00` and `end=2026-11-19T00:00:00`

### AC-4: Blank date means today
- **Given** Kimai returns no timesheets
- **When** the tool is called with `date="  "`
- **Then** `date` is `2026-11-18`

### AC-5: Day without entries
- **Given** Kimai returns no timesheets
- **When** the tool is called with `date=2026-11-07`
- **Then** the result has `isError: false`, `entries` is empty, `totalHours` is 0.0 and `runningEntry` is `false`

### AC-6: Future date is allowed
- **Given** Kimai returns `{"id":510,"begin":"2026-11-20T09:00:00+0100","end":"2026-11-20T10:00:00+0100"}`
- **When** the tool is called with `date=2026-11-20`
- **Then** the result has `isError: false`, `totalHours` is 1.0 and `entries` contains one entry with `id` 510

### AC-7: Entries of neighbouring days are not listed
- **Given** Kimai returns `{"id":520,"begin":"2026-11-02T09:00:00+0100","end":"2026-11-02T17:00:00+0100"}`, `{"id":521,"begin":"2026-11-03T09:00:00+0100","end":"2026-11-03T10:00:00+0100"}` and `{"id":522,"begin":"2026-11-04T09:00:00+0100","end":"2026-11-04T17:00:00+0100"}`
- **When** the tool is called with `date=2026-11-03`
- **Then** `entries` contains exactly one entry, with `id` 521, and `totalHours` is 1.0

### AC-8: Entry from the previous evening is listed with its day part
- **Given** Kimai returns `{"id":530,"begin":"2026-11-03T22:00:00+0100","end":"2026-11-04T02:00:00+0100"}`
- **When** the tool is called with `date=2026-11-04`
- **Then** `entries` is exactly one entry with `"id":530`, `"begin":"2026-11-03T22:00"`, `"end":"2026-11-04T02:00"` and `"hours":2.0`, and `totalHours` is 2.0

### AC-9: Entry into the next day is listed with its day part
- **Given** Kimai returns the timesheet of AC-8
- **When** the tool is called with `date=2026-11-03`
- **Then** `entries` is exactly one entry with `"id":530`, `"begin":"2026-11-03T22:00"`, `"end":"2026-11-04T02:00"` and `"hours":2.0`

### AC-10: Entry ending exactly at midnight belongs to the previous day only
- **Given** Kimai returns `{"id":540,"begin":"2026-11-03T22:00:00+0100","end":"2026-11-04T00:00:00+0100"}`
- **When** the tool is called with `date=2026-11-04`
- **Then** `entries` is empty and `totalHours` is 0.0

### AC-11: Running entry is listed with 0 hours
- **Given** now is Wednesday 2026-11-18 10:00 and Kimai returns `{"id":550,"begin":"2026-11-18T08:00:00+0100","end":null}` and `{"id":551,"begin":"2026-11-18T06:00:00+0100","end":"2026-11-18T07:30:00+0100"}`
- **When** the tool is called without `date`
- **Then** `runningEntry` is `true`, `totalHours` is 1.5, and `entries` contains, in this order, the entry with `id` 551 and `{"id":550,"begin":"2026-11-18T08:00","end":null,"hours":0.0,"project":"Website Relaunch (ACME)","activity":"Development","description":null}`

### AC-12: Running entry from the previous day is listed
- **Given** Kimai returns `{"id":560,"begin":"2026-11-17T22:00:00+0100","end":null}`
- **When** the tool is called without `date`
- **Then** `entries` contains the entry with `id` 560, `"end":null` and `"hours":0.0`, and `runningEntry` is `true`

### AC-13: Ties are sorted by id
- **Given** Kimai returns `{"id":571,"begin":"2026-11-03T09:00:00+0100","end":"2026-11-03T10:00:00+0100"}` and `{"id":570,"begin":"2026-11-03T09:00:00+0100","end":"2026-11-03T09:30:00+0100"}`
- **When** the tool is called with `date=2026-11-03`
- **Then** the `id` values in `entries` are `570`, `571` in this order

### AC-14: Rounding
- **Given** Kimai returns `{"id":580,"begin":"2026-11-03T09:00:00+0100","end":"2026-11-03T09:20:00+0100"}` and `{"id":581,"begin":"2026-11-03T10:00:00+0100","end":"2026-11-03T10:20:00+0100"}`
- **When** the tool is called with `date=2026-11-03`
- **Then** both entries have `hours` 0.33 and `totalHours` is 0.67

### AC-15: Real elapsed time on the DST end
- **Given** now is Monday 2026-10-26 10:00 and Kimai returns `{"id":590,"begin":"2026-10-25T01:00:00+0200","end":"2026-10-25T04:00:00+0100"}`
- **When** the tool is called with `date=2026-10-25`
- **Then** the entry with `id` 590 has `"begin":"2026-10-25T01:00"`, `"end":"2026-10-25T04:00"` and `"hours":4.0`

### AC-16: All result pages are read
- **Given** Kimai answers `page=1` with `X-Total-Pages: 2` and `{"id":600,"begin":"2026-11-03T08:00:00+0100","end":"2026-11-03T12:00:00+0100"}`, and `page=2` with `{"id":601,"begin":"2026-11-03T13:00:00+0100","end":"2026-11-03T17:00:00+0100"}`
- **When** the tool is called with `date=2026-11-03`
- **Then** `entries` contains the entries with `id` 600 and 601, and `totalHours` is 8.0

### AC-17: Invalid date format
- **When** the tool is called with `date=03.11.2026`
- **Then** the result has `isError: true` with `Invalid date: expected YYYY-MM-DD.` and Kimai receives no request

### AC-18: Non-existent date
- **When** the tool is called with `date=2026-02-30`
- **Then** the result has `isError: true` with `Invalid date: expected YYYY-MM-DD.` and Kimai receives no request

### AC-19: Missing configuration
- **Given** `KIMAI_API_TOKEN` is not set
- **When** the tool is called with `date=2026-11-03`
- **Then** the result has `isError: true` with `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.`

### AC-20: Rejected token does not leak
- **Given** Kimai answers HTTP 401
- **When** the tool is called with `date=2026-11-03`
- **Then** the result has `isError: true` with `Kimai rejected the API token (HTTP 401).` and the text does not contain `secret-token`

### AC-21: Kimai server error
- **Given** Kimai answers HTTP 503
- **When** the tool is called with `date=2026-11-03`
- **Then** the result has `isError: true` with `Kimai request failed: HTTP 503.`

### AC-22: Tool only reads
- **Given** the setup of AC-1
- **When** the tool is called with `date=2026-11-03`
- **Then** every request Kimai receives uses the method `GET`

### AC-23: Tool listing
- **When** the client lists the tools
- **Then** `get_day_timesheets` is listed with exactly the optional argument `date` and the annotation `readOnlyHint: true`

## Out of scope

- Date ranges, weeks or months; several dates per call.
- Filtering by project, activity, customer or description.
- Other users' timesheets.
- Daily target, missing hours, public holidays or weekend information for the day (see
  specs 001 and 003).
- Counting elapsed time of running entries.
- Tags, rates, billable flags, `exported` or any other timesheet field.
- Updating or deleting entries.
- Resolving project or activity names via `/api/projects` or `/api/activities`.

## Open questions
