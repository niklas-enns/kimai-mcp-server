package de.openvalue.kimai.mcp.timesheet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;

/**
 * Spec 002, rules 14d–14e: the {@code requestState} carried between the rounds of a stateless
 * prompt. It binds the call's arguments and, after the project prompt, the picked project. The
 * client echoes it back unchanged; it is opaque to the client and not trusted by the server,
 * which only uses it after checking it against the current call's arguments.
 *
 * @param date the {@code date} argument as given
 * @param begin the {@code begin} argument as given
 * @param end the {@code end} argument as given
 * @param description the normalized description, or {@code null} if absent
 * @param project the picked project ID, or {@code null} before the project prompt was answered
 */
record PromptState(String date, String begin, String end, String description, String project) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int VERSION = 1;

    static PromptState of(String date, String begin, String end, Optional<String> description) {
        return new PromptState(date, begin, end, description.orElse(null), null);
    }

    PromptState withProject(String projectId) {
        return new PromptState(date, begin, end, description, projectId);
    }

    /** Whether {@code other} describes the same entry (arguments), ignoring the picked project. */
    boolean sameEntry(PromptState other) {
        return Objects.equals(date, other.date) && Objects.equals(begin, other.begin)
                && Objects.equals(end, other.end) && Objects.equals(description, other.description);
    }

    String encode() {
        ObjectNode node = JSON.createObjectNode()
                .put("v", VERSION)
                .put("date", date)
                .put("begin", begin)
                .put("end", end);
        if (description != null) {
            node.put("description", description);
        }
        if (project != null) {
            node.put("project", project);
        }
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(node.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The decoded state, or empty if {@code raw} is not a state this class produced. */
    static Optional<PromptState> decode(String raw) {
        try {
            JsonNode node = JSON.readTree(new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8));
            if (node == null || !node.isObject() || node.path("v").asInt() != VERSION) {
                return Optional.empty();
            }
            String date = text(node, "date");
            String begin = text(node, "begin");
            String end = text(node, "end");
            if (date == null || begin == null || end == null) {
                return Optional.empty();
            }
            return Optional.of(new PromptState(date, begin, end, text(node, "description"), text(node, "project")));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
