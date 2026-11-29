package de.openvalue.kimai.mcp.acceptance;

import io.quarkus.test.common.ResourceArg;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance test for spec 002 with {@code KIMAI_API_TOKEN} not set. */
@QuarkusTest
@WithTestResource(value = Spec002WireMockResource.class,
        initArgs = @ResourceArg(name = "withToken", value = "false"))
class Spec002MissingConfigurationTest extends Spec002AcceptanceSupport {

    @Test
    @DisplayName("AC-38: Missing configuration")
    void ac38_missingConfiguration() {
        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.");
        assertNoElicitation();
    }
}
