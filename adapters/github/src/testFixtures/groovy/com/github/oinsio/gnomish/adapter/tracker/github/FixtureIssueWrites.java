package com.github.oinsio.gnomish.adapter.tracker.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;

/**
 * The issue-level writes of the dynamic GitHub fixture (FR16 of add-subscription-limit-gate):
 * "create an issue" and "update an issue", answered from the shared {@link FixtureIssueRegistry}
 * as GitHub answers them — a created issue takes the repository's next number, an update of an
 * issue the registry never held is a {@code 404}, and both answers carry the issue's state. An
 * update edits the title and body it names and closes the issue when it names {@code closed};
 * like GitHub, it does not reopen an issue it was not asked to.
 *
 * <p>Test-only: never shipped. Split from {@link FixtureGithubTransformer}, which routes to it.
 */
record FixtureIssueWrites(FixtureIssueRegistry registry) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** {@code POST /repos/{owner}/{repo}/issues}: an open issue with the title, body and labels sent. */
    ResponseDefinition create(String requestBody) {
        JsonNode request = read(requestBody);
        FixtureIssue issue = registry.issueFor(registry.nextIssueNumber());
        issue.title(request.path("title").asText());
        issue.body(request.path("body").asText());
        for (JsonNode label : request.path("labels")) {
            issue.addLabel(label.asText());
        }
        return answer(201, issue);
    }

    /** {@code PATCH /repos/{owner}/{repo}/issues/{number}}: the fields sent, applied in place. */
    ResponseDefinition update(int number, String requestBody) {
        if (registry.isUnknown(number)) {
            return aResponse().withStatus(404).withBody("{\"message\":\"Not Found\"}").build();
        }
        JsonNode request = read(requestBody);
        FixtureIssue issue = registry.issueFor(number);
        if (request.has("title")) {
            issue.title(request.path("title").asText());
        }
        if (request.has("body")) {
            issue.body(request.path("body").asText());
        }
        if ("closed".equals(request.path("state").asText())) {
            issue.close();
        }
        return answer(200, issue);
    }

    private static ResponseDefinition answer(int status, FixtureIssue issue) {
        var node = MAPPER.createObjectNode()
                .put("number", issue.number())
                .put("title", issue.title())
                .put("body", issue.body())
                .put("state", issue.isClosed() ? "closed" : "open");
        return aResponse().withStatus(status).withBody(node.toString()).build();
    }

    private static JsonNode read(String requestBody) {
        try {
            return MAPPER.readTree(requestBody);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse an issue request body", e);
        }
    }
}
