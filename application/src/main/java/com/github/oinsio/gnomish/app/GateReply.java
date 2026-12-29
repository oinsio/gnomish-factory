package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.DecisionBuilder;
import com.github.oinsio.gnomish.domain.engine.HumanAuthor;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.function.Function;

/**
 * A human's reply to a task that waits at a gate (glossary "Gate"): the text, who gave it and when. It is the {@code
 * --decision} of {@code run --resume}, or the last tracker reply {@code take} collected. The reply is
 * optional, since a gate asks no question, and the medium it came from decides both the author the
 * decision records and the family its text is minted in, so neither is chosen again by a reader.
 *
 * <p>What the reply means is decided elsewhere: {@link DecisionBuilder#answering}, the one decision
 * builder, reads its first line, and the task run decides whether the gate is approved (design D9,
 * D12 of add-signal-transitions). A plain final class rather than a record, because PIT cannot
 * redefine a record that holds behaviour (hcoles/pitest#1285).
 *
 * <p>Implements FR10, FR11 of add-signal-transitions.
 */
final class GateReply {

    private final String text;
    private final HumanAuthor author;
    private final Function<String, UntrustedText> family;
    private final Instant at;

    private GateReply(String text, HumanAuthor author, Function<String, UntrustedText> family, Instant at) {
        this.text = text;
        this.author = author;
        this.family = family;
        this.at = at;
    }

    /** The reply posted in the tracker, collected by a {@code take} at {@code at}; never blank. */
    static GateReply fromTracker(String text, Instant at) {
        return new GateReply(text, HumanAuthor.TRACKER, UntrustedText::tracker, at);
    }

    /** The {@code --decision} of a {@code run --resume} started at {@code at}; never blank. */
    static GateReply fromOperator(String text, Instant at) {
        return new GateReply(text, HumanAuthor.OPERATOR, UntrustedText::operator, at);
    }

    /**
     * What the one decision builder makes of this reply at the gate of {@code gated}: the decision, and
     * the line the reply opened with when the decision does not carry the line's directive. A reply at
     * a gate answers no question, so the escalation a gate may still record is not handed over.
     *
     * @param gated the run read off the tip, at a gate; its decisions are the ones a {@code Supersedes}
     *     line may name; never null
     * @param definition the task's pinned pipeline, whose rules say which signals a human may give;
     *     never null
     */
    DecisionBuilder.Answer answer(TaskRun gated, PipelineDefinition definition) {
        return DecisionBuilder.answering(
                definition, gated.state().position(), null, gated.context().decisions(), text, author, at);
    }

    /** A piece of this reply's text, minted in the family of the medium the reply came from. */
    UntrustedText minted(String piece) {
        return family.apply(piece);
    }
}
