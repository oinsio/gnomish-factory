package com.github.oinsio.gnomish.adapter.tracker.github;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;

/**
 * The JSON of the issue-level calls {@link GithubIssues} makes (FR16 of add-subscription-limit-gate):
 * the request bodies it sends and the fields it reads from GitHub's answers. Pure JSON work — no
 * call, no decision about a status code.
 *
 * <p>Every failure to read an answer is a {@link GithubFeedQueryException}, the adapter's read-side
 * failure; {@link GithubIssues} turns it into a write failure where the answer belongs to a write.
 * The title and body of a listed issue are minted as tracker text here, at the read (design D3 of
 * type-untrusted-text).
 *
 * <p>Implements FR16 of add-subscription-limit-gate.
 */
final class GithubIssueJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private GithubIssueJson() {}

    /** {@code {"title": …, "body": …, "labels": [label]}}, the body of a create. */
    static String create(GithubIssueText text, String label) {
        return write(new CreateBody(text.title(), text.body(), List.of(label)));
    }

    /** {@code {"title": …, "body": …}}, the body of a rewrite, which leaves the state alone. */
    static String rewrite(GithubIssueText text) {
        return write(new RewriteBody(text.title(), text.body()));
    }

    /** {@code {"state": "closed"}}, the body of a close. */
    static String close() {
        return write(new CloseBody("closed"));
    }

    /** The {@code number} of a created issue's answer. */
    static int number(String answer) {
        JsonNode number = read(answer).path("number");
        if (!number.isIntegralNumber()) {
            throw new GithubFeedQueryException("GitHub's issue answer carries no issue number");
        }
        return number.asInt();
    }

    /** The {@code state} of an issue's answer: open or closed, and nothing else. */
    static GithubIssueWrite state(String answer) {
        String state = read(answer).path("state").asText("");
        return switch (state) {
            case "open" -> GithubIssueWrite.OPEN;
            case "closed" -> GithubIssueWrite.CLOSED;
            default -> throw new GithubFeedQueryException("GitHub's issue answer carries no known state");
        };
    }

    /** The entries of a List Issues answer that are issues, pull requests left out, in wire order. */
    static List<GithubIssueEntry> entries(String answer) {
        List<GithubIssueEntry> entries = new ArrayList<>();
        for (JsonNode entry : read(answer)) {
            if (entry.has("pull_request")) {
                continue;
            }
            // The tracker mint (design D3 of type-untrusted-text): a title and a body are written
            // by whoever may edit the issue, so they enter the factory as tracker carriers.
            entries.add(new GithubIssueEntry(
                    entry.path("number").asInt(),
                    UntrustedText.tracker(entry.path("title").asText("")),
                    UntrustedText.tracker(entry.path("body").asText("")),
                    labelNames(entry)));
        }
        return List.copyOf(entries);
    }

    private static List<String> labelNames(JsonNode entry) {
        List<String> names = new ArrayList<>();
        for (JsonNode label : entry.path("labels")) {
            names.add(label.path("name").asText(""));
        }
        return List.copyOf(names);
    }

    private static JsonNode read(String answer) {
        try {
            return MAPPER.readTree(answer);
        } catch (JsonProcessingException e) {
            throw new GithubFeedQueryException("Failed to parse GitHub's issue answer", e);
        }
    }

    private static String write(Object body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize an issue request body", e);
        }
    }

    private record CreateBody(String title, String body, List<String> labels) {}

    private record RewriteBody(String title, String body) {}

    private record CloseBody(String state) {}
}
