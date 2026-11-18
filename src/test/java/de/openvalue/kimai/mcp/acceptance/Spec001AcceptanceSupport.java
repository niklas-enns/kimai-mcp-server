package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusMock;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;

/**
 * Spec 001 test helper: shared Given/When steps for the acceptance tests of
 * {@code summarize_current_month_gaps}. Only uses the interface defined in the spec
 * (Clock bean, configuration, WireMock stubs, MCP tool call).
 */
abstract class Spec001AcceptanceSupport {

    static final String TOOL = "summarize_current_month_gaps";
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final double DELTA = 1e-9;

    @Spec001WireMockResource.Kimai
    WireMockServer kimai;

    @Spec001WireMockResource.HolidayApi
    WireMockServer holidayApi;

    @TestHTTPResource
    URI testUri;

    /** Result of a tool call: the isError flag and the text content. */
    record ToolResult(boolean isError, String text) {
        JsonObject json() {
            assertFalse(isError, "Expected a successful tool result but got an error: " + text);
            return new JsonObject(text);
        }
    }

    @BeforeEach
    void defaultGiven() {
        kimai.resetAll();
        holidayApi.resetAll();
        // Default: today is Wednesday 2026-11-18 10:00 in Europe/Berlin.
        today(LocalDateTime.of(2026, 11, 18, 10, 0));
        // Default: the holiday API returns no public holidays.
        holidaysRespond(200, "{\"status\":\"success\",\"feiertage\":[]}");
        // Default: Kimai returns a single empty page.
        kimaiReturns();
    }

    void today(LocalDateTime localNow) {
        Clock clock = Clock.fixed(localNow.atZone(BERLIN).toInstant(), BERLIN);
        QuarkusMock.installMockForType(clock, Clock.class);
    }

    void holidaysRespond(int status, String body) {
        holidayApi.stubFor(get(anyUrl()).willReturn(aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body)));
    }

    /** Kimai returns the given timesheets as a single page. */
    void kimaiReturns(String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets")).willReturn(page(1, timesheets)));
    }

    /** Kimai returns the given timesheets for the given page number. */
    void kimaiReturnsPage(int page, int totalPages, String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(page(totalPages, timesheets)));
    }

    void kimaiResponds(int status) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets")).willReturn(aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"code\":" + status + ",\"message\":\"error\"}")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder page(
            int totalPages, String... timesheets) {
        return aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withHeader("X-Total-Pages", String.valueOf(totalPages))
                .withBody("[" + String.join(",", timesheets) + "]");
    }

    /** A finished Kimai timesheet; begin and end are ISO-8601 with offset, e.g. 2026-11-03T09:00:00+0100. */
    static String timesheet(String begin, String end) {
        return "{\"begin\":\"" + begin + "\",\"end\":\"" + end + "\"}";
    }

    /** A running Kimai timesheet (end is null). */
    static String runningTimesheet(String begin) {
        return "{\"begin\":\"" + begin + "\",\"end\":null}";
    }

    ToolResult callTool() {
        McpAssured.baseUri = testUri;
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        AtomicReference<ToolResult> result = new AtomicReference<>();
        try {
            client.when()
                    .toolsCall(TOOL, Map.of(), response -> {
                        StringBuilder text = new StringBuilder();
                        response.content().forEach(c -> text.append(c.asText().text()));
                        result.set(new ToolResult(response.isError(), text.toString()));
                    })
                    .thenAssertResults();
        } finally {
            client.disconnect();
        }
        assertNotNull(result.get(), "Tool did not return a result");
        return result.get();
    }

    static JsonObject gap(JsonObject result, String date) {
        JsonArray gaps = result.getJsonArray("gaps");
        for (int i = 0; i < gaps.size(); i++) {
            JsonObject gap = gaps.getJsonObject(i);
            if (date.equals(gap.getString("date"))) {
                return gap;
            }
        }
        return null;
    }

    static List<String> gapDates(JsonObject result) {
        JsonArray gaps = result.getJsonArray("gaps");
        List<String> dates = new ArrayList<>();
        for (int i = 0; i < gaps.size(); i++) {
            dates.add(gaps.getJsonObject(i).getString("date"));
        }
        return dates;
    }

    static void assertGap(JsonObject result, String date, double trackedHours, double missingHours) {
        JsonObject gap = gap(result, date);
        if (gap == null) {
            fail("Expected a gap for " + date + " in " + result.getJsonArray("gaps"));
        }
        assertEquals(trackedHours, gap.getDouble("trackedHours"), DELTA, "trackedHours of " + date);
        assertEquals(missingHours, gap.getDouble("missingHours"), DELTA, "missingHours of " + date);
    }

    static void assertNoGap(JsonObject result, String date) {
        assertFalse(gapDates(result).contains(date), date + " must not appear in gaps");
    }
}
