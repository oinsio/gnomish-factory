package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How an {@link Answer} is written: the wire document {@code executor-answer.schema.json} accepts,
 * the inverse of {@link AnswerReader}. What the answer does not have is left out: an absent
 * ranking, rationale or key, a signal's empty findings, an absent result rule, place or details,
 * and an absent run URL. A result's details are written as its {@code properties.details}, a run's
 * URL as the run's {@code properties.runUrl} (design D23 of migrate-verify-to-executor-contract), and a
 * result's symbol as the {@code fullyQualifiedName} of its first logical location (design D10 of
 * add-signal-transitions).
 *
 * <p>A machine writer, and so an exit: every carrier the answer holds is written as the JSON string
 * it was read from, into a document only {@link ResultFileReader} reads back, minting it again
 * (NFR-S2).
 *
 * <p>Implements FR3, NFR-S2 of define-executor-contract; FR5, FR6 of
 * migrate-verify-to-executor-contract; FR5, FR13 of add-signal-transitions.
 */
@UntrustedExit
final class AnswerWriter {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private AnswerWriter() {}

    static ObjectNode write(Answer answer) {
        ObjectNode node = NODES.objectNode();
        switch (answer) {
            case Answer.Verdict verdict -> {
                node.put("kind", AnswerKind.VERDICT.wire());
                node.set("sarif", sarif(verdict.runs()));
            }
            case Answer.Select select -> {
                node.put("kind", AnswerKind.SELECT.wire());
                node.put("chosen", select.chosen().raw());
                texts(node, "ranking", select.ranking());
                optional(node, "rationale", select.rationale());
            }
            case Answer.DecisionRequest request -> {
                node.put("kind", AnswerKind.DECISION_REQUEST.wire());
                node.put("question", request.question().raw());
                texts(node, "options", request.options());
                if (request.continuationKey() != null) {
                    node.put("continuationKey", request.continuationKey());
                }
            }
            case Answer.Signal signal -> {
                node.put("kind", AnswerKind.SIGNAL.wire());
                node.put("name", signal.name().raw());
                if (!signal.findings().isEmpty()) {
                    node.set("findings", sarif(signal.findings()));
                }
            }
        }
        return node;
    }

    private static ObjectNode sarif(List<SarifRun> log) {
        ObjectNode sarif = NODES.objectNode().put("version", Answer.Verdict.SARIF_VERSION);
        ArrayNode runs = sarif.putArray("runs");
        for (SarifRun run : log) {
            ObjectNode written = runs.addObject();
            written.putObject("tool").putObject("driver").put("name", run.tool().raw());
            ArrayNode results = written.putArray("results");
            for (SarifResult result : run.results()) {
                result(results.addObject(), result);
            }
            UntrustedText runUrl = run.runUrl();
            if (runUrl != null) {
                written.putObject("properties").put("runUrl", runUrl.raw());
            }
        }
        return sarif;
    }

    private static void result(ObjectNode node, SarifResult result) {
        optional(node, "ruleId", result.ruleId());
        node.put("level", result.level().wire());
        node.putObject("message").put("text", result.message().raw());
        UntrustedText details = result.details();
        if (details != null) {
            node.putObject("properties").put("details", details.raw());
        }
        ObjectNode location = location(result);
        if (!location.isEmpty()) {
            node.putArray("locations").add(location);
        }
    }

    /** The one location {@code result} names; empty when it names none. */
    private static ObjectNode location(SarifResult result) {
        ObjectNode physical = NODES.objectNode();
        UntrustedText uri = result.uri();
        if (uri != null) {
            physical.putObject("artifactLocation").put("uri", uri.raw());
        }
        Integer startLine = result.startLine();
        if (startLine != null) {
            physical.putObject("region").put("startLine", startLine);
        }
        ObjectNode location = NODES.objectNode();
        if (!physical.isEmpty()) {
            location.set("physicalLocation", physical);
        }
        UntrustedText symbol = result.symbol();
        if (symbol != null) {
            location.putArray("logicalLocations").addObject().put("fullyQualifiedName", symbol.raw());
        }
        return location;
    }

    private static void texts(ObjectNode node, String field, List<UntrustedText> texts) {
        if (!texts.isEmpty()) {
            ArrayNode array = node.putArray(field);
            texts.forEach(text -> array.add(text.raw()));
        }
    }

    private static void optional(ObjectNode node, String field, @Nullable UntrustedText value) {
        if (value != null) {
            node.put(field, value.raw());
        }
    }
}
