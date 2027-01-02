package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one builder of a {@link Decision} a resume appends (design D4 as amended 2026-11-21, D8 row
 * "The question a decision answers" of extract-agent-round-runner): both resume paths — {@code
 * take}'s tracker reply and {@code run}'s {@code --decision} — call it, so the stage a decision is
 * scoped to and the question it records are decided once.
 *
 * <p>The question comes from the consumed outcome's report, as the caller read it from the
 * registered commit through the parse the resume already uses — never from a report a later write
 * carried forward. Only a {@link EscalationReport.DecisionNeeded} records one; it lands in the
 * decision commit together with the reply, so no commit holds a reply without its question (D9).
 *
 * <p>A reply whose first non-blank line, the whitespace around it dropped, is the {@link
 * SupersedeLine} — {@code Supersedes: #<n>} — overrules record {@code n} of the decisions recorded so
 * far (design D8 as amended 2026-12-07, tasks 5.4a and 5.4b, of add-decision-arbiter): {@link
 * #answering} is handed those decisions, so it alone decides whether the number names an earlier
 * record, and it is the supersede's one producer. A line that begins with {@code supersedes},
 * letter case ignored, and is not that line naming an earlier record is handed back as the {@link
 * Answer#unhonoured} line the caller's layer reports.
 *
 * <p>A reply that opens with the {@link SignalLine} gives its signal when the law holds a rule for the
 * decision's stage and that signal that allows a human ({@link Advancement#holds}); any other line that
 * begins with {@code signal} is handed back the same way (design D7, D9, D16 of
 * add-signal-transitions). Where the signal leads is not decided here: {@link TaskRun#handle} asks
 * {@link Advancement} when the decision is applied.
 *
 * <p>A decided arbiter consult is its third caller, through {@link #consulted} (design D7 of
 * add-decision-arbiter).
 *
 * <p>Implements FR9, NFR-R2 of extract-agent-round-runner; FR5, NFR-R1 of add-decision-arbiter; FR9, FR10,
 * NFR-S2 of add-signal-transitions.
 */
public final class DecisionBuilder {

    /** What separates a consult's chosen option from its rationale in the decision's body. */
    static final String RATIONALE = "\n\nRationale: ";

    private DecisionBuilder() {}

    /**
     * The decision a reply makes, and the line the reply opened with when it meant a directive the
     * decision does not carry.
     *
     * @param decision the decision to record; never null
     * @param unhonoured the line to report; empty when the decision carries the line's directive or the
     *     reply opens with none
     */
    public record Answer(Decision decision, Optional<UnhonouredLine> unhonoured) {}

    /**
     * Builds the decision that consumes a recorded outcome.
     *
     * @param definition the pipeline whose rules say which signals a human may give; never null
     * @param position the parked state's position: its stage scopes the decision — at a gate the
     *     stage that passed, none past the pipeline's end
     * @param consumed the report of the escalated outcome the decision consumes, or {@code null}
     *     when the consumed outcome carries none
     * @param recorded the task's decisions recorded so far, in order — the list the new decision is
     *     appended to, so record {@code n} is {@code recorded.get(n - 1)}; never null
     * @param reply the human's reply, carried verbatim, its {@code Supersedes} or {@code Signal} line
     *     included; never blank
     * @param author who replied: {@link HumanAuthor#TRACKER} on the {@code take} path, {@link
     *     HumanAuthor#OPERATOR} on {@code run}; the record carries its token (design D9 as amended
     *     2026-12-07 of add-decision-arbiter), so no caller spells one
     * @param time the instant the caller read from its own time source
     * @return the decision, recording the request it answers when {@code consumed} is one, and the
     *     record it supersedes or the signal it gives when the reply's first non-blank line names one
     */
    public static Answer answering(
            PipelineDefinition definition,
            Position position,
            @Nullable EscalationReport consumed,
            List<Decision> recorded,
            String reply,
            HumanAuthor author,
            Instant time) {
        String stage =
                switch (position) {
                    case Position.AtStage(String name) -> name;
                    // FR1 of make-checkpoint-gate-durable: a gate names the stage that passed.
                    case Position.AwaitingApproval(String gate) -> gate;
                    case Position.PipelineEnd() -> null;
                };
        // A consult history is the escalation's, never the request's (FR6 of add-decision-arbiter).
        EscalationReport.@Nullable DecisionNeeded answers = consumed instanceof EscalationReport.DecisionNeeded asked
                ? new EscalationReport.DecisionNeeded(asked.question(), asked.options())
                : null;
        // D8 as amended 2026-12-07 of add-decision-arbiter: a human's decision is always task-wide,
        // and overrules record n when its first non-blank line names one the task already records.
        Integer supersedes = null;
        UnhonouredLine unhonoured = null;
        switch (SupersedeLine.read(reply)) {
            case SupersedeLine.Names names when names.number() <= recorded.size() -> supersedes = names.number();
            case SupersedeLine.Names names -> unhonoured = new UnhonouredLine.OfSupersede(names.line());
            case SupersedeLine.Mistyped mistyped -> unhonoured = new UnhonouredLine.OfSupersede(mistyped.line());
            case SupersedeLine.Absent absent -> {
                // No line: the reply is read as before.
            }
        }
        // D7 of add-signal-transitions: the signal is given only when a rule of the stage takes it from a human.
        // A reply has one opening line (ReplyOpening), so at most one of the two reads names or mistypes a
        // directive, and unhonoured is assigned at most once.
        Optional<Signal> signal = Optional.empty();
        switch (SignalLine.read(reply)) {
            case SignalLine.Names names
            when mayGive(definition, stage, names.signal()) -> signal = Optional.of(names.signal());
            case SignalLine.Names names -> unhonoured = new UnhonouredLine.OfSignal(names.line());
            case SignalLine.Mistyped mistyped -> unhonoured = new UnhonouredLine.OfSignal(mistyped.line());
            case SignalLine.Absent absent -> {
                // No line: the reply gives no signal.
            }
        }
        Decision decision =
                new Decision(reply, stage, author.token(), time, answers, DecisionScope.TASK, supersedes, signal);
        return new Answer(decision, Optional.ofNullable(unhonoured));
    }

    /** Whether the law lets a human give {@code signal} at {@code stage}; never past the pipeline's end, which has no stage. */
    private static boolean mayGive(PipelineDefinition definition, @Nullable String stage, Signal signal) {
        return stage != null && Advancement.holds(definition, new RuleRef(stage, signal), SignalSource.HUMAN);
    }

    /**
     * Builds the decision a decided arbiter consult made, from the asking round's recorded stop
     * (design D4, D7, D12 as amended 2026-12-07 of add-decision-arbiter): its body is the request's own
     * option text the consult chose, with the consult's rationale beneath it when it gave one — the
     * text later rounds are briefed with, through the console exit the consult's choice was compared
     * in; it answers the recorded request, is authored by the recorded consult executor's registry
     * name, never the word "arbiter", and is stamped with the recorded instant. The record is the one
     * input on the live path and on recovery alike, so the decision a resume rolls forward is the one
     * the live run would have recorded. Its scope is the recorded consult's, which the stage's {@code
     * decisions.scope} named when the consult was issued (D8 as amended 2026-12-07). A choice of the
     * law's option gives the signal of its rule, and the request it answers says which options the law
     * added (design D8 of add-signal-transitions).
     *
     * @param stage the stage whose round asked; never blank
     * @param asked the asking round's recorded stop; never null
     * @return the decision, recording the request it answers; empty when the stop records no consult
     *     or a consult that did not decide
     */
    public static Optional<Decision> consulted(String stage, Stop.DecisionNeeded asked) {
        RecordedConsult consult = asked.consult();
        if (consult == null || !(consult.outcome() instanceof RecordedConsult.Decided decided)) {
            return Optional.empty();
        }
        var rationale = decided.rationale();
        String body = rationale == null || rationale.isBlank()
                ? decided.chosen().wording().forConsole()
                : decided.chosen().wording().forConsole() + RATIONALE + rationale.forConsole();
        return Optional.of(new Decision(
                body,
                stage,
                consult.author(),
                consult.at(),
                new EscalationReport.DecisionNeeded(asked.question(), asked.options()),
                consult.scope(),
                // An arbiter's decision never overrules a record (D8, second amendment of 2026-12-07).
                null,
                signalOf(decided.chosen())));
    }

    /**
     * The signal the recorded consult of {@code asked} chose, which the decision {@link #consulted}
     * builds from it records.
     *
     * @param asked the asking round's recorded stop; never null
     * @return the signal; empty when no consult decided, or it chose an option of the gnome
     */
    static Optional<Signal> chosenSignal(Stop.DecisionNeeded asked) {
        RecordedConsult consult = asked.consult();
        return consult != null && consult.outcome() instanceof RecordedConsult.Decided decided
                ? signalOf(decided.chosen())
                : Optional.empty();
    }

    /** The signal a choice gives: the law's option gives its rule's, the gnome's gives none (D8 of add-signal-transitions). */
    private static Optional<Signal> signalOf(ConsultOption chosen) {
        return switch (chosen) {
            case ConsultOption.Law(var ignored, var signal) -> Optional.of(signal);
            case ConsultOption.Gnome ignored -> Optional.empty();
        };
    }
}
