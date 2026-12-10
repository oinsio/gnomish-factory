package com.github.oinsio.gnomish.adapter.tracker.github;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The one owner of a condition issue's record (task 7.3, FR5, NFR-S1 of add-subscription-limit-gate):
 * the structural first line of the issue body, a hidden HTML comment carrying one-line JSON, rendered
 * by {@link #render} and read back by {@link #read}, followed by the human text:
 *
 * <pre>{@code
 * <!-- gnomish-condition {"executor":"claude","account":"default","reason":"quota","scope":["opus"],"resetsAt":"2026-12-09T15:00:00Z","strikes":1,"recordedBy":"gnomish-factory-x7k2q1","recordedAt":"2026-12-09T10:00:00Z"} -->
 * Held until …; close this issue to end the hold.
 * }</pre>
 *
 * <p>An {@link UntrustedParser}: a human may edit the body, so it is read as tracker text and every
 * field is held to a grammar — executor, account, reason and each scope family to one token grammar
 * (a superset of the contract's family grammar and of the reason tokens), the instance to {@link
 * InstanceIdSyntax}, the instants to ISO-8601 — and a body that does not open with a readable record
 * is {@link ConditionReading.Unreadable}, never an exception: one garbled issue must not break the
 * listing of the others (NFR-S1). Unknown fields are ignored, so a later writer may add one; a
 * breaking change of the format takes a new prefix. {@code resetsAt} is the one optional field.
 *
 * <p>The renderer refuses a record the reader would not read back, so a written record is listed
 * as written or not written at all; it escapes {@code >} inside the JSON, so no field can end the
 * hidden comment early.
 *
 * <p>Implements FR5, FR16, NFR-S1 of add-subscription-limit-gate.
 */
@UntrustedParser
final class GithubConditionRecord {

    private static final String PREFIX = "<!-- gnomish-condition ";
    private static final String SUFFIX = " -->";

    /** Longer than any record this class renders, short enough that a pasted essay is refused. */
    static final int MAX_LINE_CHARS = 4096;

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private GithubConditionRecord() {}

    /**
     * The issue body: the record line, a newline, then {@code humanText} verbatim.
     *
     * @throws IllegalArgumentException if a field of {@code record} is outside the grammar {@link
     *     #read} accepts, so it would be listed as unreadable
     */
    static String render(ConditionRecord record, String humanText) {
        ObjectNode json = MAPPER.createObjectNode();
        // The key's components are condition tokens by construction (ConditionKey owns the grammar).
        json.put("executor", record.key().executor());
        json.put("account", record.key().account());
        json.put("reason", token(record.reason()));
        json.set("scope", scopeJson(record.scope()));
        Instant resetsAt = record.resetsAt();
        if (resetsAt != null) {
            json.put("resetsAt", resetsAt.toString());
        }
        json.put("strikes", record.strikes());
        json.put("recordedBy", instance(record.recordedBy()));
        json.put("recordedAt", record.recordedAt().toString());
        return PREFIX + json.toString().replace(">", "\\u003e") + SUFFIX + "\n" + humanText;
    }

    /**
     * The record the body's first line carries, or {@link ConditionReading.Unreadable} when it
     * carries none this version can read.
     */
    static ConditionReading read(UntrustedText body) {
        String text = body.forParsing();
        int newline = text.indexOf('\n');
        // strip(): an edit in GitHub's web form turns the line end into CRLF.
        String line = (newline < 0 ? text : text.substring(0, newline)).strip();
        if (line.length() > MAX_LINE_CHARS || !line.startsWith(PREFIX) || !line.endsWith(SUFFIX)) {
            return new ConditionReading.Unreadable();
        }
        try {
            JsonNode json = MAPPER.readTree(line.substring(PREFIX.length(), line.length() - SUFFIX.length()));
            return new ConditionReading.Written(record(json));
        } catch (JsonProcessingException | IllegalArgumentException | DateTimeParseException e) {
            return new ConditionReading.Unreadable();
        }
    }

    private static ConditionRecord record(JsonNode json) {
        JsonNode strikes = json.path("strikes");
        if (!strikes.canConvertToInt() || !strikes.isIntegralNumber()) {
            throw new IllegalArgumentException("strikes is not an integer");
        }
        return new ConditionRecord(
                new ConditionKey(text(json, "executor"), text(json, "account")),
                token(text(json, "reason")),
                scope(json.path("scope")),
                resetsAt(json.path("resetsAt")),
                strikes.intValue(),
                instance(text(json, "recordedBy")),
                Instant.parse(text(json, "recordedAt")));
    }

    /**
     * The JSON form of a model scope — an array of its family words, each a condition token, empty
     * for every model: the one writer of a scope on GitHub, for this record and for the held marker
     * that names a condition by its identity ({@link GithubMarkerJson}; design D20 of
     * add-subscription-limit-gate). {@link #scope} is its reader.
     *
     * @throws IllegalArgumentException if a family is outside the token grammar
     */
    static ArrayNode scopeJson(ModelScope scope) {
        ArrayNode families = MAPPER.createArrayNode();
        scope.families().forEach(family -> families.add(token(family)));
        return families;
    }

    /**
     * The model scope a JSON array written by {@link #scopeJson} carries: the one reader of a scope on
     * GitHub, for this record and for the held marker (design D20 of add-subscription-limit-gate).
     *
     * @throws IllegalArgumentException if {@code scope} is not an array of condition tokens
     */
    static ModelScope scope(JsonNode scope) {
        if (!scope.isArray()) {
            throw new IllegalArgumentException("scope is not an array");
        }
        List<String> families = new ArrayList<>();
        for (JsonNode family : scope) {
            families.add(token(textOf(family)));
        }
        return new ModelScope(families);
    }

    private static @Nullable Instant resetsAt(JsonNode resetsAt) {
        return resetsAt.isMissingNode() || resetsAt.isNull() ? null : Instant.parse(textOf(resetsAt));
    }

    private static String text(JsonNode json, String field) {
        return textOf(json.path(field));
    }

    private static String textOf(JsonNode node) {
        if (!node.isTextual()) {
            throw new IllegalArgumentException("not a string");
        }
        return node.textValue();
    }

    /**
     * {@code value} when it is a condition token, the one grammar of executor, account, reason and
     * family, owned by {@link ConditionKey#isToken}; {@link GithubMarkerJson} holds a held marker's
     * key to it too, so the key a marker names reads back exactly as the record's (FR9, FR12 of
     * add-subscription-limit-gate).
     *
     * @throws IllegalArgumentException if {@code value} is outside the grammar
     */
    static String token(String value) {
        if (!ConditionKey.isToken(value)) {
            throw new IllegalArgumentException("not a condition token");
        }
        return value;
    }

    private static String instance(String value) {
        return InstanceIdSyntax.of(value).orElseThrow(() -> new IllegalArgumentException("not an instance id"));
    }
}
