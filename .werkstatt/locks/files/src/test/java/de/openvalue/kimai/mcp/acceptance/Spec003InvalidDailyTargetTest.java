package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 003 with {@code KIMAI_DAILY_TARGET_HOURS=abc}. */
@QuarkusTest
@TestProfile(Spec003InvalidDailyTargetTest.DailyTargetAbc.class)
@WithTestResource(Spec003WireMockResource.class)
class Spec003InvalidDailyTargetTest extends Spec003AcceptanceSupport {

    /** Spec 003, AC-19: daily target configured with a non-numeric value. */
    public static class DailyTargetAbc implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("kimai.daily-target-hours", "abc");
        }
    }

    @Test
    @DisplayName("AC-19: Invalid daily target")
    void ac19_invalidDailyTarget() {
        ToolResult result = callTool();

        assertTrue(result.isError(), "Expected isError: true");
        assertEquals("Invalid KIMAI_DAILY_TARGET_HOURS: must be a number greater than 0 and at most 24.",
                result.text());
    }
}
