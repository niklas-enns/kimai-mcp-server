package de.openvalue.kimai.mcp.timesheet;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Spec 002 write boundary: the only production class that sends non-GET requests to Kimai.
 * It offers exactly one domain-specific operation and reads the Kimai URL and API token from
 * configuration itself, so callers can never choose a URL, path, token or raw body. Sends one
 * request per call and never retries. The API token is only put into the Authorization header.
 */
@ApplicationScoped
public class KimaiWriteClient {

    private static final DateTimeFormatter KIMAI_LOCAL_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @Inject
    ObjectMapper objectMapper;

    @ConfigProperty(name = "kimai.url")
    Optional<String> kimaiUrl;

    @ConfigProperty(name = "kimai.api-token")
    Optional<String> apiToken;

    /**
     * Creates one finished timesheet for the token owner (no {@code user} field is sent).
     * Begin and end are sent without offset; Kimai interprets them in the user's time zone.
     *
     * @return the ID of the new timesheet
     * @throws KimaiException with the user-facing error text if Kimai rejects the request or is unreachable
     */
    public long createTimesheet(LocalDateTime begin, LocalDateTime end, long projectId, long activityId,
            Optional<String> description) throws KimaiException {
        String url = kimaiUrl.filter(s -> !s.isBlank()).orElse(null);
        String token = apiToken.filter(s -> !s.isBlank()).orElse(null);
        if (url == null || token == null) {
            throw new KimaiException("Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.");
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("begin", KIMAI_LOCAL_DATE_TIME.format(begin));
        body.put("end", KIMAI_LOCAL_DATE_TIME.format(end));
        body.put("project", projectId);
        body.put("activity", activityId);
        description.filter(d -> !d.isBlank()).ifPresent(d -> body.put("description", d));

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(stripTrailingSlash(url) + "/api/timesheets"))
                    .timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize the timesheet", e);
        }

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new KimaiException("Kimai request failed: unreachable.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KimaiException("Kimai request failed: unreachable.");
        }

        int status = response.statusCode();
        if (status == 400) {
            List<String> messages = validationMessages(response.body());
            throw new KimaiException(messages.isEmpty()
                    ? "Kimai rejected the timesheet (HTTP 400)."
                    : "Kimai rejected the timesheet (HTTP 400): " + String.join("; ", messages));
        }
        if (status == 401 || status == 403) {
            throw new KimaiException("Kimai rejected the API token (HTTP " + status + ").");
        }
        if (status < 200 || status > 299) {
            throw new KimaiException("Kimai request failed: HTTP " + status + ".");
        }
        try {
            return objectMapper.readTree(response.body()).path("id").asLong();
        } catch (IOException e) {
            throw new IllegalStateException("Kimai returned an unreadable timesheet", e);
        }
    }

    /**
     * Extracts the messages of Kimai's form-error body: top-level {@code errors.errors} as
     * {@code <message>}, then {@code errors.children.<field>.errors} as {@code <field>: <message>}.
     */
    private List<String> validationMessages(String body) {
        List<String> messages = new ArrayList<>();
        JsonNode errors;
        try {
            errors = objectMapper.readTree(body).path("errors");
        } catch (IOException | RuntimeException e) {
            return messages;
        }
        for (JsonNode message : errors.path("errors")) {
            if (message.isTextual()) {
                messages.add(message.asText());
            }
        }
        for (Map.Entry<String, JsonNode> child : errors.path("children").properties()) {
            for (JsonNode message : child.getValue().path("errors")) {
                if (message.isTextual()) {
                    messages.add(child.getKey() + ": " + message.asText());
                }
            }
        }
        return messages;
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
