package de.openvalue.kimai.mcp.gaps;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Reads German public holidays from api-feiertage.de. */
@ApplicationScoped
public class HolidayClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @Inject
    ObjectMapper objectMapper;

    /**
     * Returns the public holidays (date to name, sorted by date) of the given year and state,
     * or empty if the holiday API cannot be reached, answers with a non-2xx status, does not
     * report {@code "status": "success"} or sends an unreadable response. The caller turns an
     * empty result into a warning in the tool output.
     */
    public Optional<Map<LocalDate, String>> fetchHolidays(String baseUrl, int year, String state) {
        try {
            URI base = URI.create(baseUrl);
            String separator = base.getPath() == null || base.getPath().isEmpty() ? "/?" : "?";
            URI uri = URI.create(baseUrl + separator
                    + "years=" + year
                    + "&states=" + URLEncoder.encode(state, StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(TIMEOUT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() > 299) {
                return Optional.empty();
            }
            JsonNode root = objectMapper.readTree(response.body());
            if (!"success".equals(root.path("status").asText(null))) {
                return Optional.empty();
            }
            Map<LocalDate, String> holidays = new TreeMap<>();
            for (JsonNode entry : root.path("feiertage")) {
                holidays.putIfAbsent(LocalDate.parse(entry.path("date").asText()), entry.path("fname").asText());
            }
            return Optional.of(holidays);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
