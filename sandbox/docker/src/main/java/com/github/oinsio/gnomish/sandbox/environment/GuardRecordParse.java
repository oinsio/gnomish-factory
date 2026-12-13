package com.github.oinsio.gnomish.sandbox.environment;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.github.oinsio.gnomish.domain.engine.Finding;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The one parse of a line of the guard's record stream into a {@link GuardRecord} (design D3 of
 * fix-egress-denial-channel).
 *
 * <p>A line is a record only when the <em>whole</em> line is exactly one JSON object with nothing
 * before or after it, its envelope has the fixed shapes — {@code gnomish} the literal {@code
 * egress}, {@code v} the integer {@code 1}, {@code start} 32 lower-case hex digits, {@code seq} a
 * positive integer, {@code type} a known token — and its type's own fields are present. A reader
 * that matches a whole line cannot be fed a record through a field of another writer's line
 * (NFR-S1): a record text quoted inside a longer line is not a record.
 *
 * <p>Every other line answers empty, and every empty answer is a dropped line: the caller counts
 * each one for the read's one aggregate line (FR2, NFR-O1). No reason travels with the answer on
 * purpose — the line's own bytes are box-influenced, and the count is what the operator needs.
 *
 * <p>Guard output is inert data: every string field is cut to {@link DenialFieldCap}'s head, and a
 * denied path is cut at its query string, which is the gnome's own payload, not destination
 * metadata (NFR-S1 of fix-denial-report-attachment).
 *
 * <p>Implements FR2, NFR-S1 of fix-egress-denial-channel.
 */
final class GuardRecordParse {

    private static final ObjectReader READER = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build()
            .reader()
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private static final Pattern START = Pattern.compile("[0-9a-f]{32}");

    private GuardRecordParse() {}

    /**
     * The record this line is, or empty when it is not one — a line the caller drops and counts.
     *
     * @param line one line of the record stream, without its line break; never null
     * @return the record, or empty for any line that is not a whole record of a known type
     */
    static Optional<GuardRecord> parse(String line) {
        if (!line.startsWith("{") || !line.endsWith("}")) {
            return Optional.empty();
        }
        JsonNode node;
        try {
            node = READER.readTree(line);
        } catch (JsonProcessingException e) {
            // throwable-not-subject: a malformed line is a dropped line; the caller counts it.
            return Optional.empty();
        }
        if (!"egress".equals(node.path("gnomish").textValue()) || positive(node.path("v")) != 1) {
            return Optional.empty();
        }
        String start = node.path("start").textValue();
        long seq = positive(node.path("seq"));
        if (start == null || !START.matcher(start).matches() || seq < 1) {
            return Optional.empty();
        }
        String token = node.path("type").textValue();
        return GuardRecord.Type.fromWire(token == null ? "" : token).flatMap(type -> switch (type) {
            case DENY -> denied(node).map(f -> new GuardRecord.Deny(start, seq, f));
            case SELF_CHECK -> host(node).map(h -> new GuardRecord.SelfCheck(start, seq, h));
            case OVERFLOW -> overflow(start, seq, node);
        });
    }

    /**
     * The path up to its query string (NFR-S1 of fix-denial-report-attachment): the query is
     * request payload the gnome chose, not metadata about the destination it was denied.
     */
    static String withoutQuery(String path) {
        int query = path.indexOf('?');
        return query < 0 ? path : path.substring(0, query);
    }

    private static Optional<GuardRecord> overflow(String start, long seq, JsonNode node) {
        long suppressed = positive(node.path("suppressed"));
        return suppressed < 1 ? Optional.empty() : Optional.of(new GuardRecord.Overflow(start, seq, suppressed));
    }

    /**
     * One denied request to one finding: the message names the destination, the location carries
     * host:port plus the path when one exists (UX3 of add-sandbox-core), the details carry the
     * request kind and method.
     */
    private static Optional<Finding> denied(JsonNode node) {
        return host(node).map(host -> {
            JsonNode port = node.path("port");
            String destination = port.canConvertToInt() ? host + ":" + port.asInt() : host;
            String path = DenialFieldCap.capped(withoutQuery(node.path("path").asText("")));
            String method = DenialFieldCap.capped(node.path("method").asText(""));
            String kind = DenialFieldCap.capped(node.path("kind").asText("connect"));
            return new Finding(
                    "egress denied: " + destination,
                    path.isEmpty() ? destination : destination + path,
                    method.isEmpty() ? "kind=" + kind : "kind=" + kind + " method=" + method);
        });
    }

    /** The record's host, capped; empty when it is absent, not a string, or blank. */
    private static Optional<String> host(JsonNode node) {
        String host = node.path("host").textValue();
        return host == null || host.isBlank() ? Optional.empty() : Optional.of(DenialFieldCap.capped(host));
    }

    /**
     * The node's value when it is an integer that fits a {@code long}, otherwise 0; every caller
     * requires a value of at least 1, so 0 is a refusal.
     */
    private static long positive(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToLong() ? node.longValue() : 0;
    }
}
