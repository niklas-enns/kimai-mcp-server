package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.ResourceArg;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 003 with {@code KIMAI_API_TOKEN} not set. */
@QuarkusTest
@WithTestResource(value = Spec003WireMockResource.class,
        initArgs = @ResourceArg(name = "withToken", value = "false"))
class Spec003MissingConfigurationTest extends Spec003AcceptanceSupport {

    @Test
    @DisplayName("AC-22: Missing configuration")
    void ac22_missingConfiguration() {
        ToolResult result = callTool();

        assertTrue(result.isError(), "Expected isError: true");
        assertEquals("Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.", result.text());
    }
}
