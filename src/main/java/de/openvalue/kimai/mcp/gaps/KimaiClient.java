package de.openvalue.kimai.mcp.gaps;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Timesheet;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only Kimai client: sends only GET requests (timesheets, visible projects and activities).
 * Writes go through {@code KimaiWriteClient} (spec 002). The API token is only ever put into
 * the Authorization header; it never appears in exceptions or logs.
 */
@ApplicationScoped
public class KimaiClient {

    /** Kimai sends offsets as {@code +0100}; {@code +01:00} and {@code Z} are accepted too. */
    private static final DateTimeFormatter KIMAI_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss[XXX][XX]");
    private static final DateTimeFormatter QUERY_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** Failure talking to Kimai; the message is the user-facing error text from spec 001. */
    public static class KimaiException extends Exception {
        public KimaiException(String message) {
            super(message);
        }
    }

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @Inject
    ObjectMapper objectMapper;

    /**
     * An existing timesheet with its Kimai ID, project ID, activity ID and description
     * ({@code null} if Kimai has none); {@code end} is {@code null} for a running entry.
     */
    public record ExistingTimesheet(long id, long project, long activity, String description, OffsetDateTime begin,
            OffsetDateTime end) {
    }

    /**
     * A timesheet as returned with {@code full=true}: project, customer and activity names instead
     * of IDs. {@code description} is {@code null} if Kimai has none; {@code end} is {@code null}
     * for a running entry.
     */
    public record DetailedTimesheet(long id, OffsetDateTime begin, OffsetDateTime end, String description,
            String projectName, String customerName, String activityName) {
    }

    /** A visible Kimai project; {@code customer} is Kimai's {@code parentTitle}. */
    public record Project(long id, String name, String customer) {
    }

    /** A visible Kimai activity. */
    public record Activity(long id, String name) {
    }

    /** Fetches all pages of timesheets between {@code begin} and {@code end} (local date-times). */
    public List<Timesheet> fetchTimesheets(String baseUrl, String apiToken, LocalDateTime begin, LocalDateTime end)
            throws KimaiException {
        return fetchExistingTimesheets(baseUrl, apiToken, begin, end).stream()
                .map(t -> new Timesheet(t.begin(), t.end()))
                .toList();
    }

    /** Fetches all visible projects ({@code GET /api/projects?visible=1}). */
    public List<Project> fetchVisibleProjects(String baseUrl, String apiToken) throws KimaiException {
        URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/projects?visible=1");
        List<Project> projects = new ArrayList<>();
        for (JsonNode node : getJson(uri, apiToken, "project list")) {
            projects.add(new Project(node.path("id").asLong(), node.path("name").asText(),
                    node.path("parentTitle").asText()));
        }
        return projects;
    }

    /** Fetches all visible activities of a project ({@code GET /api/activities?project=..&visible=1}). */
    public List<Activity> fetchVisibleActivities(String baseUrl, String apiToken, long projectId)
            throws KimaiException {
        URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/activities?project=" + projectId + "&visible=1");
        List<Activity> activities = new ArrayList<>();
        for (JsonNode node : getJson(uri, apiToken, "activity list")) {
            activities.add(new Activity(node.path("id").asLong(), node.path("name").asText()));
        }
        return activities;
    }

    private JsonNode getJson(URI uri, String apiToken, String what) throws KimaiException {
        HttpResponse<String> response = send(getRequest(uri, apiToken));
        checkStatus(response.statusCode());
        try {
            return objectMapper.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException("Kimai returned an unreadable " + what, e);
        }
    }

    /** Fetches all pages of timesheets, including their IDs, between {@code begin} and {@code end}. */
    public List<ExistingTimesheet> fetchExistingTimesheets(String baseUrl, String apiToken, LocalDateTime begin,
            LocalDateTime end) throws KimaiException {
        List<ExistingTimesheet> timesheets = new ArrayList<>();
        for (String body : fetchTimesheetPages(baseUrl, apiToken, begin, end, "")) {
            timesheets.addAll(parse(body));
        }
        return timesheets;
    }

    /**
     * Fetches all pages of timesheets between {@code begin} and {@code end} with {@code full=true},
     * so that project (with customer) and activity come as objects with their names (spec 004).
     */
    public List<DetailedTimesheet> fetchDetailedTimesheets(String baseUrl, String apiToken, LocalDateTime begin,
            LocalDateTime end) throws KimaiException {
        List<DetailedTimesheet> timesheets = new ArrayList<>();
        for (String body : fetchTimesheetPages(baseUrl, apiToken, begin, end, "&full=true")) {
            timesheets.addAll(parseDetailed(body));
        }
        return timesheets;
    }

    /** Reads all result pages of {@code GET /api/timesheets} (via {@code X-Total-Pages}) and returns their bodies. */
    private List<String> fetchTimesheetPages(String baseUrl, String apiToken, LocalDateTime begin,
            LocalDateTime end, String extraQuery) throws KimaiException {
        List<String> bodies = new ArrayList<>();
        int page = 1;
        int totalPages;
        do {
            URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/timesheets"
                    + "?begin=" + QUERY_DATE_TIME.format(begin)
                    + "&end=" + QUERY_DATE_TIME.format(end)
                    + extraQuery
                    + "&page=" + page);
            HttpResponse<String> response = send(getRequest(uri, apiToken));
            checkStatus(response.statusCode());
            bodies.add(response.body());
            totalPages = response.headers().firstValue("X-Total-Pages").map(KimaiClient::parsePages).orElse(1);
            page++;
        } while (page <= totalPages);
        return bodies;
    }

    /**
     * Fetches the token owner's latest stopped timesheets ending by {@code end}, newest begin
     * first (spec 002, recent query). Only the first page of {@code size} entries is read.
     */
    public List<ExistingTimesheet> fetchRecentTimesheets(String baseUrl, String apiToken, LocalDateTime end,
            int size) throws KimaiException {
        URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/timesheets"
                + "?end=" + QUERY_DATE_TIME.format(end)
                + "&state=2&orderBy=begin&order=DESC"
                + "&size=" + size
                + "&page=1");
        HttpResponse<String> response = send(getRequest(uri, apiToken));
        checkStatus(response.statusCode());
        return parse(response.body());
    }

    private static HttpRequest getRequest(URI uri, String apiToken) {
        return HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + apiToken)
                .header("Accept", "application/json")
                .GET()
                .build();
    }

    private static void checkStatus(int status) throws KimaiException {
        if (status == 401 || status == 403) {
            throw new KimaiException("Kimai rejected the API token (HTTP " + status + ").");
        }
        if (status < 200 || status > 299) {
            throw new KimaiException("Kimai request failed: HTTP " + status + ".");
        }
    }

    private HttpResponse<String> send(HttpRequest request) throws KimaiException {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new KimaiException("Kimai request failed: unreachable.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KimaiException("Kimai request failed: unreachable.");
        }
    }

    private List<ExistingTimesheet> parse(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            List<ExistingTimesheet> result = new ArrayList<>();
            for (JsonNode node : root) {
                JsonNode endNode = node.get("end");
                OffsetDateTime end = endNode == null || endNode.isNull() ? null : parseDateTime(endNode.asText());
                JsonNode descriptionNode = node.get("description");
                String description = descriptionNode == null || descriptionNode.isNull() ? null
                        : descriptionNode.asText();
                result.add(new ExistingTimesheet(node.path("id").asLong(), node.path("project").asLong(),
                        node.path("activity").asLong(), description, parseDateTime(node.get("begin").asText()), end));
            }
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Kimai returned an unreadable timesheet list", e);
        }
    }

    private List<DetailedTimesheet> parseDetailed(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            List<DetailedTimesheet> result = new ArrayList<>();
            for (JsonNode node : root) {
                result.add(new DetailedTimesheet(node.path("id").asLong(),
                        parseDateTime(node.get("begin").asText()), nullableDateTime(node.get("end")),
                        nullableText(node.get("description")),
                        node.path("project").path("name").asText(),
                        node.path("project").path("customer").path("name").asText(),
                        node.path("activity").path("name").asText()));
            }
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Kimai returned an unreadable timesheet list", e);
        }
    }

    private static OffsetDateTime nullableDateTime(JsonNode node) {
        return node == null || node.isNull() ? null : parseDateTime(node.asText());
    }

    private static String nullableText(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    static OffsetDateTime parseDateTime(String value) {
        return OffsetDateTime.parse(value, KIMAI_DATE_TIME);
    }

    private static int parsePages(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
