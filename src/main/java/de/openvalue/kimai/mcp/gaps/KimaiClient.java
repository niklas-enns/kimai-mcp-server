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
import java.util.Optional;

/**
 * Read-only Kimai client: sends only GET requests (timesheets, project and activity names).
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

    /** An existing timesheet with its Kimai ID; {@code end} is {@code null} for a running entry. */
    public record ExistingTimesheet(long id, OffsetDateTime begin, OffsetDateTime end) {
    }

    /** Fetches all pages of timesheets between {@code begin} and {@code end} (local date-times). */
    public List<Timesheet> fetchTimesheets(String baseUrl, String apiToken, LocalDateTime begin, LocalDateTime end)
            throws KimaiException {
        return fetchExistingTimesheets(baseUrl, apiToken, begin, end).stream()
                .map(t -> new Timesheet(t.begin(), t.end()))
                .toList();
    }

    /**
     * Fetches the name of a Kimai entity, e.g. {@code fetchName(url, token, "projects", 12)} for
     * {@code GET /api/projects/12}. Returns empty if Kimai answers 404.
     */
    public Optional<String> fetchName(String baseUrl, String apiToken, String collection, long id)
            throws KimaiException {
        URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/" + collection + "/" + id);
        HttpResponse<String> response = send(getRequest(uri, apiToken));
        int status = response.statusCode();
        if (status == 404) {
            return Optional.empty();
        }
        checkStatus(status);
        try {
            return Optional.of(objectMapper.readTree(response.body()).path("name").asText());
        } catch (IOException e) {
            throw new IllegalStateException("Kimai returned an unreadable " + collection + " entry", e);
        }
    }

    /** Fetches all pages of timesheets, including their IDs, between {@code begin} and {@code end}. */
    public List<ExistingTimesheet> fetchExistingTimesheets(String baseUrl, String apiToken, LocalDateTime begin,
            LocalDateTime end) throws KimaiException {
        List<ExistingTimesheet> timesheets = new ArrayList<>();
        int page = 1;
        int totalPages;
        do {
            URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/timesheets"
                    + "?begin=" + QUERY_DATE_TIME.format(begin)
                    + "&end=" + QUERY_DATE_TIME.format(end)
                    + "&page=" + page);
            HttpResponse<String> response = send(getRequest(uri, apiToken));
            checkStatus(response.statusCode());
            timesheets.addAll(parse(response.body()));
            totalPages = response.headers().firstValue("X-Total-Pages").map(KimaiClient::parsePages).orElse(1);
            page++;
        } while (page <= totalPages);
        return timesheets;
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
                result.add(new ExistingTimesheet(node.path("id").asLong(), parseDateTime(node.get("begin").asText()),
                        end));
            }
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Kimai returned an unreadable timesheet list", e);
        }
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
