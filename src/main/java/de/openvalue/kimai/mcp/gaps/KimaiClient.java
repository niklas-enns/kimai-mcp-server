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
 * Reads the token owner's timesheets from the Kimai REST API. The API token is only ever
 * put into the Authorization header; it never appears in exceptions or logs.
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

    /** Fetches all pages of timesheets between {@code begin} and {@code end} (local date-times). */
    public List<Timesheet> fetchTimesheets(String baseUrl, String apiToken, LocalDateTime begin, LocalDateTime end)
            throws KimaiException {
        List<Timesheet> timesheets = new ArrayList<>();
        int page = 1;
        int totalPages;
        do {
            URI uri = URI.create(stripTrailingSlash(baseUrl) + "/api/timesheets"
                    + "?begin=" + QUERY_DATE_TIME.format(begin)
                    + "&end=" + QUERY_DATE_TIME.format(end)
                    + "&page=" + page);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + apiToken)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = send(request);
            int status = response.statusCode();
            if (status == 401 || status == 403) {
                throw new KimaiException("Kimai rejected the API token (HTTP " + status + ").");
            }
            if (status < 200 || status > 299) {
                throw new KimaiException("Kimai request failed: HTTP " + status + ".");
            }
            timesheets.addAll(parse(response.body()));
            totalPages = response.headers().firstValue("X-Total-Pages").map(KimaiClient::parsePages).orElse(1);
            page++;
        } while (page <= totalPages);
        return timesheets;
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

    private List<Timesheet> parse(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            List<Timesheet> result = new ArrayList<>();
            for (JsonNode node : root) {
                JsonNode endNode = node.get("end");
                OffsetDateTime end = endNode == null || endNode.isNull() ? null : parseDateTime(endNode.asText());
                result.add(new Timesheet(parseDateTime(node.get("begin").asText()), end));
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
