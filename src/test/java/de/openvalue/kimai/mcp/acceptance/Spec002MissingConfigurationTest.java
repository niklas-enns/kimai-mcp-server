package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.ResourceArg;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance tests for spec 002 with {@code KIMAI_API_TOKEN} not set. */
@QuarkusTest
@WithTestResource(value = Spec002WireMockResource.class,
        initArgs = @ResourceArg(name = "withToken", value = "false"))
class Spec002MissingConfigurationTest extends Spec002AcceptanceSupport {

    @Test
    @DisplayName("AC-33: Missing configuration")
    void ac33_missingConfiguration() {
        ToolResult result = call(defaultArgs(), CANCEL);

        assertTrue(result.isError(), "Expected isError: true but got: " + result.text());
        assertEquals("Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.", result.text());
        assertTrue(elicitations.isEmpty(), "No elicitation request expected, but got: " + elicitations);
    }
}
