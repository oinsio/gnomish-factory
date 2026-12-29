package com.github.oinsio.gnomish.adapter.agent.claude;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.oinsio.gnomish.adapter.agent.ReplyFindings;
import com.github.oinsio.gnomish.adapter.agent.runner.DialectAnswer;
import com.github.oinsio.gnomish.executorcontract.Answer;
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson;
import com.github.oinsio.gnomish.executorcontract.SarifResult;
import com.github.oinsio.gnomish.executorcontract.SarifRun;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * What a {@code transform} reply the {@link ClaudeAnswerSchema} accepted becomes. A round that is done
 * states no answer. A question becomes the contract's {@code decision-request}, and a signal the
 * contract's {@code signal}. The schema is flat, so it cannot tie a field to an outcome. This class
 * holds that tie: a reply whose fields say two things is a malformed answer, because reading it by its
 * outcome alone would lose the other half without a word.
 *
 * <p>Implements FR19 of extract-agent-round-runner; FR5, FR13, NFR-S1 of add-signal-transitions.
 */
final class ClaudeTransformAnswer {

    /** The contract's kind word of a decision request. */
    private static final String DECISION_REQUEST_KIND = "decision-request";

    private ClaudeTransformAnswer() {}

    /**
     * The answer {@code reply} states. An outcome with no conversion here is one the schema offers and
     * this method forgot, so it throws.
     *
     * @param reply the reply, accepted by the schema; never null
     * @return the answer; never null
     */
    static DialectAnswer of(JsonNode reply) {
        String outcome = reply.path("outcome").asText();
        return switch (outcome) {
            case ClaudeAnswerSchema.DONE -> carriesSignal(reply) ? strayedSignal(outcome) : new DialectAnswer.NoReply();
            case ClaudeAnswerSchema.DECISION_REQUEST ->
                carriesSignal(reply) ? strayedSignal(outcome) : decisionRequest(reply);
            case ClaudeAnswerSchema.SIGNAL ->
                asks(reply)
                        ? malformed("its reply gives a signal and also asks a question; it may do only one")
                        : signal(reply);
            default ->
                throw new IllegalStateException("the transform schema offers the outcome '" + outcome
                        + "', which has no conversion into a contract answer");
        };
    }

    /**
     * The contract's {@code decision-request} document with the reply's question and options as
     * written. The runner's one read judges it against the contract, so a request with fewer than two
     * options is refused there, as a file of that shape would be.
     */
    private static DialectAnswer decisionRequest(JsonNode reply) {
        ObjectNode request = JsonNodeFactory.instance.objectNode().put("kind", DECISION_REQUEST_KIND);
        request.set("question", reply.get("question"));
        request.set("options", reply.get("options"));
        return new DialectAnswer.Replied(request);
    }

    /**
     * The contract's {@code signal} answer, each finding with the rule, the level and the place the reply
     * gave it.
     */
    private static DialectAnswer signal(JsonNode reply) {
        JsonNode names = reply.path("signal");
        if (names.size() != 1) {
            return malformed("its reply gives a signal and names " + names.size() + " signals; exactly one is needed");
        }
        List<SarifResult> results = ReplyFindings.ofSignal(reply);
        if (results.size() > Answer.Verdict.MAX_RESULTS) {
            return malformed("its reply gives a signal with " + results.size() + " findings; at most "
                    + Answer.Verdict.MAX_RESULTS + " are read");
        }
        List<SarifRun> findings =
                results.isEmpty() ? List.of() : List.of(ReplyFindings.run(ClaudeAnswer.TOOL, results));
        Answer signal = new Answer.Signal(UntrustedText.agent(names.path(0).asText()), findings);
        return new DialectAnswer.Replied(ExecutorContractJson.answerTree(signal));
    }

    private static boolean carriesSignal(JsonNode reply) {
        return !reply.path("signal").isEmpty() || !reply.path("findings").isEmpty();
    }

    private static boolean asks(JsonNode reply) {
        return !reply.path("question").asText().isBlank()
                || !reply.path("options").isEmpty();
    }

    private static DialectAnswer strayedSignal(String outcome) {
        return malformed("its reply with the outcome '" + outcome
                + "' carries a signal or findings, which only the outcome '" + ClaudeAnswerSchema.SIGNAL + "' may");
    }

    private static DialectAnswer malformed(String reason) {
        return new DialectAnswer.Malformed(UntrustedText.factory(reason));
    }
}
