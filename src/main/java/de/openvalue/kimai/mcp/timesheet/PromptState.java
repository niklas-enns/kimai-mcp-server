package de.openvalue.kimai.mcp.timesheet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.openvalue.kimai.mcp.timesheet.Inference.Reason;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;

/**
 * Spec 002, rules 14d–14e: the {@code requestState} carried between the rounds of a stateless
 * prompt. It binds the call's arguments and, for the activity prompt, the project and how it was
 * set. The client echoes it back unchanged; it is opaque to the client and not trusted by the
 * server, which only uses it after checking it against the current call's arguments.
 *
 * @param date the {@code date} argument as given
 * @param begin the {@code begin} argument as given
 * @param end the {@code end} argument as given
 * @param description the normalized description, or {@code null} if absent
 * @param projectHint the normalized {@code project} hint, or {@code null} if absent
 * @param activityHint the normalized {@code activity} hint, or {@code null} if absent
 * @param project the project ID, or {@code null} while the project is still to be picked
 * @param projectReason how the project was set, or {@code null} if {@code project} is {@code null}
 */
record PromptState(String date, String begin, String end, String description, String projectHint,
        String activityHint, String project, Reason projectReason) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int VERSION = 2;

    static PromptState of(String date, String begin, String end, Optional<String> description,
            Optional<String> projectHint, Optional<String> activityHint) {
        return new PromptState(date, begin, end, description.orElse(null), projectHint.orElse(null),
                activityHint.orElse(null), null, null);
    }

    PromptState withProject(String projectId, Reason reason) {
        return new PromptState(date, begin, end, description, projectHint, activityHint, projectId, reason);
    }

    /** Whether {@code other} describes the same call (arguments), ignoring the bound project. */
    boolean sameEntry(PromptState other) {
        return Objects.equals(date, other.date) && Objects.equals(begin, other.begin)
                && Objects.equals(end, other.end) && Objects.equals(description, other.description)
                && Objects.equals(projectHint, other.projectHint)
                && Objects.equals(activityHint, other.activityHint);
    }

    String encode() {
        ObjectNode node = JSON.createObjectNode()
                .put("v", VERSION)
                .put("date", date)
                .put("begin", begin)
                .put("end", end);
        putIfPresent(node, "description", description);
        putIfPresent(node, "projectHint", projectHint);
        putIfPresent(node, "activityHint", activityHint);
        putIfPresent(node, "project", project);
        putIfPresent(node, "projectReason", projectReason == null ? null : projectReason.name());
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
            String project = text(node, "project");
            String reasonName = text(node, "projectReason");
            Reason reason = reasonName == null ? null : Reason.valueOf(reasonName);
            if ((project == null) != (reason == null)) {
                return Optional.empty();
            }
            return Optional.of(new PromptState(date, begin, end, text(node, "description"),
                    text(node, "projectHint"), text(node, "activityHint"), project, reason));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
