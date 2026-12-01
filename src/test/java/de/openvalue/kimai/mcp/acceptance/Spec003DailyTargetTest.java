package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.vertx.core.json.JsonObject;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 003 with {@code KIMAI_DAILY_TARGET_HOURS=7.5}. */
@QuarkusTest
@TestProfile(Spec003DailyTargetTest.DailyTarget7_5.class)
@WithTestResource(Spec003WireMockResource.class)
class Spec003DailyTargetTest extends Spec003AcceptanceSupport {

    /** Spec 003, AC-18: daily target configured as 7.5 hours. */
    public static class DailyTarget7_5 implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("kimai.daily-target-hours", "7.5");
        }
    }

    @Test
    @DisplayName("AC-18: Configured daily target")
    void ac18_configuredDailyTarget() {
        kimaiReturns(
                timesheet("2026-11-03T09:00:00+0100", "2026-11-03T16:00:00+0100"),
                timesheet("2026-11-04T09:00:00+0100", "2026-11-04T16:30:00+0100"));

        JsonObject result = callTool().json();

        assertEquals(7.5, result.getDouble("dailyTargetHours"), DELTA);
        assertGap(result, "2026-11-03", 7.0, 0.5, false);
        assertNoGap(result, "2026-11-04");
    }
}
