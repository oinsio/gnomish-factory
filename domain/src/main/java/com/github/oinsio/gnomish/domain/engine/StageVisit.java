package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.DoNotMutate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/**
 * The current stage visit of a task: its {@code number}, its {@code opening} and, at a stage a
 * signal sent the task to, its {@code reason}, the {@code decision} that gave the signal and the
 * {@code findings} given with it (design D1 of model-task-run-aggregate; D7, D13 of add-signal-transitions). The number counts from 1 for the task and grows by one at each
 * visit-opening transition of {@link TaskState}, so no later visit repeats it; the opening says
 * which event began the visit. The transition that opens a visit sets all of them, in the state that
 * already carries the position.
 *
 * <p>Every visit is recorded: its number is positive and its opening is one of the six events
 * (design D3; FR4, G6). So every state has the wire form the state mapper writes.
 *
 * <p>The {@link EntryReason} answers "why does the task stand at this stage", so it lives as long as
 * the position (design D13). A visit opened {@link VisitOpening#SIGNALLED} always carries its own. A
 * visit opened {@link VisitOpening#RESUMED} or {@link VisitOpening#DECIDED} stays at the stage of the
 * visit before it and keeps that visit's reason, when it has one. The other three openings carry
 * none. {@link #next} is the one place that hands a reason on, so the presence of a reason does not
 * say that a signal opened the visit: a reader that means that asks {@link #openedBySignal}.
 *
 * <p>The {@code decision} is the number of the task's decision that gave the signal, its place in the
 * task's full decision list counted from one, as {@code Supersedes: #n} counts. It is recorded because
 * the list alone does not tell: a decision whose signal a limit refused is appended to the same list
 * with the same signal (design D13 as amended). It goes with the reason: a visit whose reason names a
 * source a decision speaks through ({@link com.github.oinsio.gnomish.domain.pipeline.SignalSource#givenByDecision}) always
 * names one, no other visit does, and {@link #next} keeps or drops both together. The one writer is
 * {@link TaskRun#handle}, which appends the decision in the same change.
 *
 * <p>The {@code findings} are what the round that gave the signal found (FR12, FR13). They go with the
 * reason as the decision does: {@link #next} keeps or drops them together, so every round at the stage
 * can be told of them until the task leaves it. A decision's signal has none, because an arbiter and a
 * human give their reason in the decision's text.
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6, FR12, FR13 of add-signal-transitions.
 *
 * @param number the visit number; positive
 * @param opening the event that began the visit; never null
 * @param reason why the task stands at the stage, when a signal sent it there; always present on a
 *     visit opened {@link VisitOpening#SIGNALLED}, present or not on one opened {@link
 *     VisitOpening#RESUMED} or {@link VisitOpening#DECIDED}, {@code null} on every other
 * @param decision the number of the decision that gave the reason's signal; present exactly when the
 *     reason's source is the arbiter or a human, and then positive
 * @param findings the findings the round gave with the signal, in the order written; copied,
 *     unmodifiable; empty when it gave none and on every visit no round's signal explains
 */
public record StageVisit(
        int number,
        VisitOpening opening,
        @Nullable EntryReason reason,
        OptionalInt decision,
        List<VerdictAnswer.Result> findings) {

    public StageVisit {
        StageVisitChecks.requirePositive(number);
        StageVisitChecks.requireReasonOfOpening(opening, reason);
        StageVisitChecks.requireDecisionOfReason(reason, decision);
        findings = StageVisitChecks.requireFindingsOfRound(reason, List.copyOf(findings));
    }

    /**
     * A visit with no findings, for the visits a decision's signal opens and for the specs that build
     * one by hand. Package-private, so no code outside the engine builds a visit that drops its
     * findings: the state mapper, the one other builder, names them.
     */
    StageVisit(int number, VisitOpening opening, @Nullable EntryReason reason, OptionalInt decision) {
        this(number, opening, reason, decision, List.of());
    }

    /**
     * A visit whose reason no decision gave and that has no findings, for the specs that build one by
     * hand; package-private as the constructor above. It names no decision, so a reason of an arbiter or
     * a human is refused here as anywhere else.
     *
     * @throws IllegalArgumentException when a decision gave the signal of {@code reason}
     */
    StageVisit(int number, VisitOpening opening, @Nullable EntryReason reason) {
        this(number, opening, reason, OptionalInt.empty());
    }

    /**
     * A visit at a stage no signal sent the task to, so it carries no reason.
     *
     * @throws IllegalArgumentException when {@code opening} is {@link VisitOpening#SIGNALLED}
     */
    public StageVisit(int number, VisitOpening opening) {
        this(number, opening, null, OptionalInt.empty());
    }

    /** The first visit of a task: number 1, opened by the start (row 1 of the state table). */
    public static StageVisit first() {
        return new StageVisit(1, VisitOpening.STARTED);
    }

    /**
     * The visit that follows this one, numbered one higher and opened by {@code opening}. It keeps
     * this visit's reason, the number of the decision that gave its signal and the findings given with it
     * when the opening leaves the task at its stage, and drops all three otherwise (design D13, D16 of add-signal-transitions).
     *
     * <p>{@code @DoNotMutate} for the JVMTI redefinition limit (hcoles/pitest#1285), as {@link
     * Decision}'s guards: measured 2026-12-26 and 2026-12-28 on {@code -PpitScope=…StageVisit}, every
     * mutant of {@link #next} and of both {@code signalled} ends the minion with RUN_ERROR. The
     * decision which openings keep a reason is {@link VisitOpening#keepsEntryReason}, and what a visit
     * may carry is {@link StageVisitChecks}: both stay in the mutation scope. Covered by {@code
     * StageVisitSpec}.
     *
     * @param opening the event that opens the next visit; never null and never {@link
     *     VisitOpening#SIGNALLED}, which {@link #signalled} opens
     * @return the next visit; never null
     */
    @DoNotMutate
    public StageVisit next(VisitOpening opening) {
        return opening.keepsEntryReason()
                ? new StageVisit(number + 1, opening, reason, decision, findings)
                : new StageVisit(number + 1, opening);
    }

    /**
     * The visit that follows this one, numbered one higher, opened by a signal a round gave, for
     * {@code reason} (design D7 of add-signal-transitions). No decision gave the signal, so the visit
     * names none.
     *
     * <p>{@code @DoNotMutate} as {@link #next}.
     *
     * @param reason the rule followed and the source of the signal; never null
     * @param findings the findings the round gave with the signal; never null, empty when it gave none
     * @return the next visit; never null
     * @throws IllegalArgumentException when a decision gave the signal of {@code reason}
     */
    @DoNotMutate
    public StageVisit signalled(EntryReason reason, List<VerdictAnswer.Result> findings) {
        return new StageVisit(number + 1, VisitOpening.SIGNALLED, reason, OptionalInt.empty(), findings);
    }

    /**
     * The visit that follows this one, numbered one higher, opened by the signal the task's decision
     * number {@code decision} gave, for {@code reason} (design D13 as amended of
     * add-signal-transitions).
     *
     * <p>{@code @DoNotMutate} as {@link #next}.
     *
     * @param reason the rule followed and the source of the signal; never null
     * @param decision the decision's place in the task's decision list, counted from one
     * @return the next visit; never null
     * @throws IllegalArgumentException when a round gave the signal of {@code reason}, or the number is
     *     not positive
     */
    @DoNotMutate
    public StageVisit signalled(EntryReason reason, int decision) {
        return new StageVisit(number + 1, VisitOpening.SIGNALLED, reason, OptionalInt.of(decision));
    }

    /**
     * The reason of the signal that opened this visit: the one test of "a signal opened this visit"
     * (design D16 of add-signal-transitions). It reads the opening, because a visit a return or a
     * decision opened keeps the reason of an earlier visit and was opened by no signal.
     *
     * <p>{@code @DoNotMutate} as {@link #next}.
     *
     * <p>Implements FR12, FR15 of add-signal-transitions.
     *
     * @return the reason, present exactly when the opening is {@link VisitOpening#SIGNALLED}
     */
    @DoNotMutate
    public Optional<EntryReason> openedBySignal() {
        return opening == VisitOpening.SIGNALLED ? Optional.ofNullable(reason) : Optional.empty();
    }
}
