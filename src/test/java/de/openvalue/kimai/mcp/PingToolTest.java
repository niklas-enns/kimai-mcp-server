package de.openvalue.kimai.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
class PingToolTest {

    @Inject
    PingTool pingTool;

    @Test
    void applicationStartsAndPingAnswers() {
        assertEquals("pong", pingTool.ping());
    }
}
