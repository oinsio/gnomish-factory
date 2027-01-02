package com.github.oinsio.gnomish.adapter.agent.claude;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.SarifLevel;
import java.util.List;
import java.util.Optional;

/**
 * The JSON Schema of the reply a Claude round answers with in every role it declares (FR3, FR4, FR19
 * of extract-agent-round-runner; design D15): the one schema the CLI is handed as {@code
 * --json-schema} and the one the dialect's answer step judges the reply against ({@link
 * ClaudeAnswer}), so the CLI's validation and the factory's cannot differ.
 *
 * <ul>
 *   <li>{@code transform}: {@code {"outcome": "done" | "decision_request", "question": string,
 *       "options": [string, ...]}} — the work is done, or a decision is asked with its question and
 *       options; written as the contract's {@code decision-request}, whose two-option floor the
 *       runner's read holds, since the subset cannot tie it to the outcome. When the request names
 *       signals, and only then, the outcome {@code "signal"} is offered too, with {@code "signal":
 *       [name, ...]} held to exactly the request's names and {@code "findings": [{"rule",
 *       "level", "message", "file", "symbol"}, ...]}; written as the contract's {@code signal} ({@link
 *       ClaudeTransformAnswer}; design D5, D10, D23 of add-signal-transitions).
 *   <li>{@code verdict}: {@code {"passed": boolean, "findings": [string, ...]}} with every finding
 *       holding a non-blank character; converted into the contract's SARIF verdict.
 *   <li>{@code decision}: {@code {"outcome": "choice" | "cannot_decide", "chosen", "ranking",
 *       "rationale"}}, the choice and the ranking held to exactly the options the request offered
 *       (design D18 of add-decision-arbiter, as amended): a {@code choice} is written as the
 *       contract's {@code select}; a {@code cannot_decide} is a declining whose {@code rationale} is
 *       the analysis, its {@code chosen} and {@code ranking} — which the flat shape makes it fill —
 *       dropped. How a declining is written is told to the arbiter by {@link #DECLINING}.
 * </ul>
 *
 * <p>Every schema is written in the subset both schema families accept: an object root, every
 * object closed ({@code additionalProperties: false}) with all its properties required, and no
 * combinator at the root — OpenAI's strict mode refuses anything else, and Claude's validator
 * accepts it. An {@code effect} request, a role the dialect does not declare, has no schema.
 *
 * <p>Implements FR3, FR4, FR19 of extract-agent-round-runner; FR4, FR6, UX2 of add-decision-arbiter;
 * FR5, FR13, NFR-S1 of add-signal-transitions.
 */
final class ClaudeAnswerSchema {

    /** The {@code transform} reply's outcome when the work is done and nothing is asked. */
    static final String DONE = "done";

    /** The {@code transform} reply's outcome when it asks a human decision. */
    static final String DECISION_REQUEST = "decision_request";

    /** The {@code transform} reply's outcome when it gives a signal; offered only with names to give. */
    static final String SIGNAL = "signal";

    /** The {@code decision} reply's outcome when it chooses one of the options. */
    static final String CHOICE = "choice";

    /** The {@code decision} reply's outcome when it declines to choose (design D18 of add-decision-arbiter). */
    static final String CANNOT_DECIDE = "cannot_decide";

    /**
     * How a {@code decision} reply is written in this dialect (design D18 of add-decision-arbiter, as
     * amended): the words the decision prompt carries after the options. When to decline is the
     * decision prompt's own rule, stated for every arbiter; this text only names the fields of the
     * {@code decision} schema that write a choice or a declining.
     */
    static final String DECLINING = """
            === Answering ===
            Your final structured reply states your answer. To choose, its "outcome" is \
            "choice", with the option you chose in "chosen", the options from best to worst \
            in "ranking" and the rule that decides it in "rationale". To decline, its \
            "outcome" is "cannot_decide", with your analysis in "rationale": what the rules \
            say about the question and why they do not settle it; "chosen" and "ranking" \
            of a declining are ignored.
            """;

    /** The levels a signal's finding may have; {@code none} is a judge's word for a passing remark. */
    private static final List<String> FINDING_LEVELS =
            List.of(SarifLevel.ERROR.wire(), SarifLevel.WARNING.wire(), SarifLevel.NOTE.wire());

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private ClaudeAnswerSchema() {}

    /**
     * The schema of {@code request}'s reply.
     *
     * @param request the run; never null
     * @return the schema, or empty for a role the dialect does not declare
     */
    static Optional<ObjectNode> of(ExecutorRequest request) {
        return switch (request.role()) {
            case TRANSFORM -> Optional.of(transform(request.roleInputs().signals()));
            case VERDICT -> Optional.of(verdict());
            case DECISION -> Optional.of(decision(request.roleInputs().options()));
            case EFFECT -> Optional.empty();
        };
    }

    private static ObjectNode transform(List<String> signals) {
        ObjectNode schema = closed("outcome", "question", "options");
        ObjectNode properties = schema.putObject("properties");
        properties.set("outcome", oneOf(List.of(DONE, DECISION_REQUEST)));
        properties.putObject("question").put("type", "string");
        properties.putObject("options").put("type", "array").putObject("items").put("type", "string");
        if (!signals.isEmpty()) {
            offerSignals(schema, signals);
        }
        return schema;
    }

    /**
     * Adds the outcome {@link #SIGNAL} to the {@code transform} schema with its two fields. The name is
     * a list because every field is required and the names are closed: a reply that gives no signal
     * needs a value that is none of them. {@link ClaudeTransformAnswer} holds the list to one name.
     */
    private static void offerSignals(ObjectNode schema, List<String> signals) {
        schema.withArray("/properties/outcome/enum").add(SIGNAL);
        schema.withArray("required").add("signal").add("findings");
        ObjectNode properties = schema.withObject("properties");
        properties.putObject("signal").put("type", "array").set("items", oneOf(signals));
        properties.putObject("findings").put("type", "array").set("items", signalFinding());
    }

    /**
     * One finding of a signal. Every field is required, so an empty {@code file} or {@code symbol} says
     * that the finding names none.
     */
    private static ObjectNode signalFinding() {
        ObjectNode schema = closed("rule", "level", "message", "file", "symbol");
        ObjectNode properties = schema.putObject("properties");
        properties.set("rule", nonBlankText());
        properties.set("level", oneOf(FINDING_LEVELS));
        properties.set("message", nonBlankText());
        properties.putObject("file").put("type", "string");
        properties.putObject("symbol").put("type", "string");
        return schema;
    }

    private static ObjectNode verdict() {
        ObjectNode schema = closed("passed", "findings");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("passed").put("type", "boolean");
        properties.putObject("findings").put("type", "array").set("items", nonBlankText());
        return schema;
    }

    private static ObjectNode nonBlankText() {
        return NODES.objectNode().put("type", "string").put("pattern", "\\S");
    }

    private static ObjectNode decision(List<String> options) {
        ObjectNode schema = closed("outcome", "chosen", "ranking", "rationale");
        ObjectNode properties = schema.putObject("properties");
        properties.set("outcome", oneOf(List.of(CHOICE, CANNOT_DECIDE)));
        properties.set("chosen", oneOf(options));
        properties.putObject("ranking").put("type", "array").set("items", oneOf(options));
        properties.putObject("rationale").put("type", "string");
        return schema;
    }

    /** A closed object schema whose properties are exactly {@code required}, all of them required. */
    private static ObjectNode closed(String... required) {
        ObjectNode schema = NODES.objectNode().put("type", "object").put("additionalProperties", false);
        ArrayNode names = schema.putArray("required");
        for (String name : required) {
            names.add(name);
        }
        return schema;
    }

    /** A closed enumeration of {@code options}, in their order; a repeated text is one value. */
    private static ObjectNode oneOf(List<String> options) {
        ObjectNode node = NODES.objectNode().put("type", "string");
        ArrayNode values = node.putArray("enum");
        options.stream().distinct().forEach(values::add);
        return node;
    }
}
