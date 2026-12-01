---
id: 003
title: Summarize time-tracking gaps of the previous month
status: approved
depends-on: [001, 002]
---

# 003 – Summarize time-tracking gaps of the previous month

## Goal

Spec 001 only checks the current month, so on the 1st it returns nothing and gaps at the
end of the previous month are no longer visible. A second read-only MCP tool lists, for
the token owner, every workday of the whole previous month on which less than the daily
target was tracked. It marks which gaps can still be filled with spec 002's
`create_timesheet_entry`, so the AI assistant can close the month properly.

## Terms

- **Token owner**, **Workday**, **Public holiday**, **Daily target**, **Tracked hours**,
  **Gap**, **Missing hours**, **Running entry**: as in spec 001.
- **Previous month**: the calendar month before the month of today, in the time zone of
  the `java.time.Clock` bean (spec 001, rule 1). On 2026-12-02 it is November 2026; on
  2027-01-04 it is December 2026.
- **Checked period**: the 1st up to and including the last day of the previous month.
  It never contains today.
- **Allowed period**: as defined in spec 002 (Terms), evaluated at the moment of the call.
- **Bookable gap**: a gap whose date lies in the allowed period, i.e. a date that
  `create_timesheet_entry` would accept right now. Because the checked period is the
  previous month, a gap is bookable only while today is in spec 002's grace window (1st
  to 3rd) and its date is on or after the third-to-last day of the previous month.

## Rules

1. The tool `summarize_previous_month_gaps` is a separate tool; `summarize_current_month_gaps`
   (spec 001) is unchanged.
2. The tool can be called on any day of the month and always checks the whole previous
   month. The checked period is never empty.
3. Unless stated otherwise in this spec, spec 001's rules apply unchanged with this
   spec's checked period: clock (rule 1), token owner only (3), splitting at local
   midnight and ignoring parts outside the checked period (4), running entries (5),
   weekends (6), public holidays (7), holiday API and its fallback warning (8, 9), gap
   threshold (10), exact calculation and rounding (11), sorting (12), daily target and
   its validation (13), all result pages (14), token secrecy (15).
4. Kimai is queried from the day before the 1st of the previous month 00:00 up to the
   1st of the current month 00:00. Parts of timesheets that fall into the current month
   (e.g. 2026-11-30 22:00 to 2026-12-01 02:00: the part from 2026-12-01 00:00 on) are
   ignored.
5. Public holidays are fetched for the year of the previous month (in January: the
   previous year). Only public holidays within the checked period that fall on Monday to
   Friday are listed in `holidays`.
6. Every gap carries `bookable`: `true` if it is a bookable gap, otherwise `false`.
7. `totalMissingHours` is the rounded sum of the exact missing durations of all gaps;
   `bookableMissingHours` is the rounded sum of the exact missing durations of the
   bookable gaps only (`0.0` if there are none).
8. The tool only reads: it sends only `GET` requests and does not depend on
   `KimaiWriteClient` (spec 002, rules 15–16).

## Interface

### Configuration

Same keys and validation as spec 001 (`KIMAI_URL`, `KIMAI_API_TOKEN`,
`KIMAI_DAILY_TARGET_HOURS`, `KIMAI_HOLIDAY_STATE`, `KIMAI_HOLIDAY_API_URL`). No new
configuration.

### Test hooks

As in spec 001: `Clock` replaced via `QuarkusMock` (`Europe/Berlin`), one
`QuarkusTestProfile` per configuration, Kimai and the holiday API stubbed with WireMock,
the tool called via `McpAssured` over streamable HTTP, assertions on `isError` and the
text content.

### MCP tool

| Tool | Arguments | Result |
|---|---|---|
| `summarize_previous_month_gaps` | none | Text content containing a JSON object (below) |

The tool description states that it lists the previous month's gaps, and that only gaps
with `bookable: true` can currently be filled with `create_timesheet_entry`.

```json
{
  "from": "2026-11-01",
  "to": "2026-11-30",
  "dailyTargetHours": 8.0,
  "totalMissingHours": 9.5,
  "bookableMissingHours": 8.0,
  "gaps": [
    { "date": "2026-11-03", "trackedHours": 6.5, "missingHours": 1.5, "bookable": false },
    { "date": "2026-11-30", "trackedHours": 0.0, "missingHours": 8.0, "bookable": true }
  ],
  "holidays": [],
  "runningEntry": false,
  "warnings": []
}
```

`from` and `to` are the first and last day of the previous month and never `null`.

### Outgoing calls

| Call | Details |
|---|---|
| `GET {KIMAI_URL}/api/timesheets` | As in spec 001, with query `begin={day before the 1st of the previous month}T00:00:00`, `end={1st of the current month}T00:00:00`, `page=N`. |
| `GET {KIMAI_HOLIDAY_API_URL}?years={year of the previous month}&states={state}` | As in spec 001. |

### Errors

Same situations and messages as spec 001 (*Errors*), returned with `isError: true`.

## Acceptance criteria

Unless stated otherwise: today is Wednesday 2026-12-02 10:00 in `Europe/Berlin` (so the
previous month is November 2026 and the allowed period starts 2026-11-28), the daily
target is 8, the holiday state is not set, `kimai.url` and `kimai.api-token`
(`secret-token`) are set, the holiday API returns `{"status":"success","feiertage":[]}`,
and Kimai returns a single page (`X-Total-Pages: 1`). The call is
`summarize_previous_month_gaps`. All times are local.

### AC-1: No entries – every workday of the previous month is a gap
- **Given** Kimai returns no timesheets
- **When** the tool is called
- **Then** `from` is `2026-11-01`, `to` is `2026-11-30`, `gaps` contains the 21 dates 2026-11-02 to 11-06, 11-09 to 11-13, 11-16 to 11-20, 11-23 to 11-27 and 11-30 in this order, each with `trackedHours` 0.0 and `missingHours` 8.0, and `totalMissingHours` is 168.0

### AC-2: Only gaps in the allowed period are bookable
- **Given** Kimai returns no timesheets
- **When** the tool is called
- **Then** the gap `2026-11-30` has `bookable` `true`, the gap `2026-11-27` and every other gap has `bookable` `false`, and `bookableMissingHours` is 8.0

### AC-3: Several bookable gaps on the 3rd
- **Given** today is Tuesday 2026-11-03 10:00 and Kimai returns a timesheet on 2026-10-29 from 09:00 to 14:00
- **When** the tool is called
- **Then** `from` is `2026-10-01`, `to` is `2026-10-31`, `gaps` contains `{"date":"2026-10-29","trackedHours":5.0,"missingHours":3.0,"bookable":true}`, `{"date":"2026-10-30","trackedHours":0.0,"missingHours":8.0,"bookable":true}` and `{"date":"2026-10-28","trackedHours":0.0,"missingHours":8.0,"bookable":false}`, and `bookableMissingHours` is 11.0

### AC-4: Nothing bookable after the grace window
- **Given** today is Tuesday 2026-12-15 10:00 and Kimai returns no timesheets
- **When** the tool is called
- **Then** `from` is `2026-11-01`, `to` is `2026-11-30`, the gap `2026-11-30` has `bookable` `false`, no gap has `bookable` `true`, `bookableMissingHours` is 0.0 and `totalMissingHours` is 168.0

### AC-5: Previous month is checked on the 1st
- **Given** today is Tuesday 2026-12-01 10:00 and Kimai returns no timesheets
- **When** the tool is called
- **Then** `to` is `2026-11-30`, the gap `2026-11-30` has `bookable` `true`, and the gap `2026-11-27` has `bookable` `false`

### AC-6: Partially tracked day
- **Given** timesheets on 2026-11-03 from 09:00 to 12:00 and from 13:00 to 16:30
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-03","trackedHours":6.5,"missingHours":1.5,"bookable":false}`

### AC-7: Day meeting or exceeding the target is not a gap
- **Given** a timesheet on 2026-11-04 from 08:00 to 16:00 and one on 2026-11-05 from 08:00 to 17:00
- **When** the tool is called
- **Then** neither `2026-11-04` nor `2026-11-05` appears in `gaps`

### AC-8: Entry crossing into the current month is split
- **Given** a timesheet from 2026-11-30 22:00 to 2026-12-01 02:00
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-30","trackedHours":2.0,"missingHours":6.0,"bookable":true}` and `2026-12-01` appears in neither `gaps` nor any other output

### AC-9: Entry starting before the previous month is split
- **Given** today is Monday 2027-01-04 10:00 and Kimai returns a timesheet from 2026-11-30 22:00 to 2026-12-01 02:00
- **When** the tool is called
- **Then** `from` is `2026-12-01`, `to` is `2026-12-31`, `gaps` contains `{"date":"2026-12-01","trackedHours":2.0,"missingHours":6.0,"bookable":false}`, and `2026-11-30` appears in neither `gaps` nor any other output

### AC-10: Kimai request carries token and period
- **Given** Kimai returns no timesheets
- **When** the tool is called
- **Then** Kimai receives `GET /api/timesheets` with header `Authorization: Bearer secret-token` and query parameters `begin=2026-10-31T00:00:00` and `end=2026-12-01T00:00:00`

### AC-11: Kimai period across the year boundary
- **Given** today is Monday 2027-01-04 10:00
- **When** the tool is called
- **Then** Kimai receives `GET /api/timesheets` with query parameters `begin=2026-11-30T00:00:00` and `end=2027-01-01T00:00:00`

### AC-12: Holidays are fetched for the previous month's year
- **Given** today is Monday 2027-01-04 10:00 and `KIMAI_HOLIDAY_STATE` is not set
- **When** the tool is called
- **Then** the holiday API receives a request with `years=2026` and `states=nw`

### AC-13: Holidays are fetched for a configured state
- **Given** `KIMAI_HOLIDAY_STATE=by`
- **When** the tool is called
- **Then** the holiday API receives a request with `years=2026` and `states=by`

### AC-14: Public holiday in the previous month is not a gap
- **Given** today is Monday 2027-01-04 10:00, Kimai returns no timesheets, and the holiday API returns `{"status":"success","feiertage":[{"date":"2026-01-01","fname":"Neujahr"},{"date":"2026-12-25","fname":"1. Weihnachtstag"},{"date":"2026-12-26","fname":"2. Weihnachtstag"}]}`
- **When** the tool is called
- **Then** `2026-12-25` does not appear in `gaps` and `holidays` is exactly `[{"date":"2026-12-25","name":"1. Weihnachtstag"}]`

### AC-15: Holiday API failure falls back to weekdays with warning
- **Given** today is Monday 2027-01-04 10:00, Kimai returns no timesheets, and the holiday API answers with HTTP 500
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-12-25","trackedHours":0.0,"missingHours":8.0,"bookable":false}`, `holidays` is empty, and `warnings` is `["Public holidays could not be determined; all weekdays were treated as workdays."]`

### AC-16: Running entry is ignored but reported
- **Given** a timesheet beginning 2026-11-27 09:00 with `end` `null`
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-27","trackedHours":0.0,"missingHours":8.0,"bookable":false}` and `runningEntry` is `true`

### AC-17: No running entry
- **Given** only finished timesheets
- **When** the tool is called
- **Then** `runningEntry` is `false`

### AC-18: Configured daily target
- **Given** `KIMAI_DAILY_TARGET_HOURS=7.5`, a timesheet on 2026-11-03 from 09:00 to 16:00 and one on 2026-11-04 from 09:00 to 16:30
- **When** the tool is called
- **Then** `dailyTargetHours` is 7.5, `gaps` contains `{"date":"2026-11-03","trackedHours":7.0,"missingHours":0.5,"bookable":false}`, and `2026-11-04` does not appear in `gaps`

### AC-19: Invalid daily target
- **Given** `KIMAI_DAILY_TARGET_HOURS=abc`
- **When** the tool is called
- **Then** the result has `isError: true` and the message `Invalid KIMAI_DAILY_TARGET_HOURS: must be a number greater than 0 and at most 24.`

### AC-20: Rounding
- **Given** a timesheet on 2026-11-30 from 09:00 to 09:20
- **When** the tool is called
- **Then** `gaps` contains `{"date":"2026-11-30","trackedHours":0.33,"missingHours":7.67,"bookable":true}` and `bookableMissingHours` is 7.67

### AC-21: All result pages are read
- **Given** Kimai answers `page=1` with `X-Total-Pages: 2` and a timesheet on 2026-11-03 from 08:00 to 16:00, and `page=2` with a timesheet on 2026-11-04 from 08:00 to 16:00
- **When** the tool is called
- **Then** neither `2026-11-03` nor `2026-11-04` appears in `gaps`

### AC-22: Missing configuration
- **Given** `KIMAI_API_TOKEN` is not set
- **When** the tool is called
- **Then** the result has `isError: true` and the message `Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.`

### AC-23: Rejected token does not leak
- **Given** Kimai answers HTTP 401
- **When** the tool is called
- **Then** the result has `isError: true`, the message `Kimai rejected the API token (HTTP 401).`, and the text does not contain `secret-token`

### AC-24: Kimai server error
- **Given** Kimai answers HTTP 503
- **When** the tool is called
- **Then** the result has `isError: true` and the message `Kimai request failed: HTTP 503.`

### AC-25: Tool only reads
- **Given** the setup of AC-6
- **When** the tool is called
- **Then** every request Kimai receives uses the method `GET`

### AC-26: Tool has no arguments
- **When** the client lists the tools
- **Then** `summarize_previous_month_gaps` is listed with no arguments, and `summarize_current_month_gaps` is still listed

## Out of scope

- Changing `summarize_current_month_gaps` or its result.
- Months other than the previous one; any tool arguments (e.g. choosing a month).
- Booking gaps; checking whether a bookable gap would overlap existing timesheets.
- Extending spec 002's allowed period or grace window.
- Vacation, sick leave, part-time schedules or per-weekday targets.
- Gaps within a day, summaries by project, activity or customer, other users' timesheets.

## Open questions
