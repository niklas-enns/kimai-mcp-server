package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 003 with {@code KIMAI_HOLIDAY_STATE=by}. */
@QuarkusTest
@TestProfile(Spec003HolidayStateTest.HolidayStateBy.class)
@WithTestResource(Spec003WireMockResource.class)
class Spec003HolidayStateTest extends Spec003AcceptanceSupport {

    /** Spec 003, AC-13: holiday state configured as {@code by}. */
    public static class HolidayStateBy implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("kimai.holiday-state", "by");
        }
    }

    @Test
    @DisplayName("AC-13: Holidays are fetched for a configured state")
    void ac13_holidaysAreFetchedForAConfiguredState() {
        callTool().json();

        holidayApi.verify(getRequestedFor(anyUrl())
                .withQueryParam("years", equalTo("2026"))
                .withQueryParam("states", equalTo("by")));
    }
}
