package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Acceptance test for spec 002: README documentation of client permissions. */
class Spec002ReadmeTest {

    @Test
    @DisplayName("AC-39: README documents client permissions")
    void ac39_readmeDocumentsClientPermissions() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("README.md"), StandardCharsets.UTF_8);

        int start = lines.indexOf("## Client permissions");
        assertTrue(start >= 0, "README.md must contain the section '## Client permissions'");
        int end = lines.size();
        for (int i = start + 1; i < lines.size(); i++) {
            if (lines.get(i).startsWith("## ")) {
                end = i;
                break;
            }
        }
        List<String> section = lines.subList(start + 1, end);

        // Collect the contents of all ```json code blocks in the section.
        List<String> jsonBlocks = new ArrayList<>();
        StringBuilder current = null;
        for (String line : section) {
            String trimmed = line.trim();
            if (current == null && trimmed.equals("```json")) {
                current = new StringBuilder();
            } else if (current != null && trimmed.startsWith("```")) {
                jsonBlocks.add(current.toString());
                current = null;
            } else if (current != null) {
                current.append(line).append('\n');
            }
        }
        assertTrue(jsonBlocks.stream().anyMatch(b -> b.contains("\"ask\"")
                        && b.contains("mcp__kimai__create_timesheet_entry")),
                "The section must contain a json code block with \"ask\" and mcp__kimai__create_timesheet_entry");

        String text = String.join("\n", section).toLowerCase(Locale.ROOT);
        assertTrue(text.contains("annotation") && text.contains("hint") && text.contains("ignore"),
                "The section must mention that tool annotations are hints the client may ignore");
    }
}
