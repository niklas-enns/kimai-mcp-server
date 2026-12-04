package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.ResourceArg;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 004 with {@code KIMAI_API_TOKEN} not set. */
@QuarkusTest
@WithTestResource(value = Spec004WireMockResource.class,
        initArgs = @ResourceArg(name = "withToken", value = "false"))
class Spec004MissingConfigurationTest extends Spec004AcceptanceSupport {

    @Test
    @DisplayName("AC-19: Missing configuration")
    void ac19_missingConfiguration() {
        ToolResult result = callToolForDate("2026-11-03");

        assertTrue(result.isError(), "Expected isError: true, got: " + result.text());
        assertEquals("Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.", result.text());
    }
}
