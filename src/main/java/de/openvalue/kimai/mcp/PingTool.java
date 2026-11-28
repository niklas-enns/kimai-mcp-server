package de.openvalue.kimai.mcp;

import io.quarkiverse.mcp.server.Tool;

/**
 * Liveness check for MCP clients.
 */
public class PingTool {

    @Tool(description = "Checks whether the Kimai MCP server is running. Returns 'pong'.")
    String ping() {
        return "pong";
    }
}
