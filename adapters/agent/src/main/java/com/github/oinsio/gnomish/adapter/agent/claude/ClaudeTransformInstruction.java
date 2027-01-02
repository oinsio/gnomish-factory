package com.github.oinsio.gnomish.adapter.agent.claude;

import com.github.oinsio.gnomish.adapter.agent.runner.AnswerForm;
import java.util.List;

/**
 * What the prompt of a {@code transform} round tells a Claude agent about its final reply: the fields
 * of the {@code transform} schema ({@link ClaudeAnswerSchema}), never a file. A round whose request
 * offers signals is told how to give one. Any other round reads the words it read before signals
 * existed.
 *
 * <p>Implements FR19 of extract-agent-round-runner; FR5, FR13 of add-signal-transitions.
 */
final class ClaudeTransformInstruction implements AnswerForm.ReplyInstruction {

    /** Claude's one answer form: the CLI's schema-enforced final output in every role. */
    static final AnswerForm FORM = new AnswerForm.SchemaEnforced(new ClaudeTransformInstruction());

    private static final String ASKING = """
            === Asking a human ===
            Your final structured reply says how the round ended. If you need a human \
            decision before you can proceed, finish your turn with a final reply whose \
            "outcome" is "decision_request", with your "question" and at least two \
            "options" to choose from. Otherwise its "outcome" is "done", with an empty \
            "question" and no "options".
            """;

    private ClaudeTransformInstruction() {}

    @Override
    public String of(List<String> signals) {
        return signals.isEmpty() ? ASKING : ASKING + givingASignal(signals);
    }

    private static String givingASignal(List<String> signals) {
        return """

                === Giving a signal ===
                If your instructions ask you to say how this stage ended, finish your turn \
                with a final reply whose "outcome" is "signal", with exactly one of these \
                names in "signal": %s. No other name is accepted. List what you found in \
                "findings", or leave it empty. Each finding has a "rule", which is a short \
                identifier of the kind of defect, a "level", which is "error" for a defect \
                that must be fixed and "warning" or "note" otherwise, a "message" that says \
                what is wrong, and the "file" and "symbol" it is in. %s Leave "file" or \
                "symbol" empty when a finding has none. A signal asks nothing: leave its \
                "question" and "options" empty. In a reply with any other "outcome", leave \
                "signal" and "findings" empty.
                """.formatted(AnswerForm.quoted(signals), AnswerForm.SAME_FINDING);
    }
}
