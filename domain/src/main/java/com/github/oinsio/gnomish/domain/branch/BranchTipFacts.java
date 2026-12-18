package com.github.oinsio.gnomish.domain.branch;

import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.VisitOpening;
import java.util.Optional;

/**
 * Everything the classifier is allowed to know about one task branch: the status of each envelope
 * and the content facts read out of them — all at the task's registered commit, never at the tip
 * (design D13 of tighten-spec-contract) — whether that registered commit is the cleanup commit, and
 * the tip's relation to it. No claim epoch is among them — the stamp on the tip is provenance, not
 * a classification input (fix-claim-epoch-fence FR1). Assembled by the adapter that owns the wire
 * format, over the tip-reader seam — never from a dirty worktree (FR5).
 *
 * <p>A value object, so classification is a pure function of it and the property-based spec can
 * generate every combination (M2).
 *
 * <p>The recorded position is a fact because a gate is a shape of its own: a tip whose {@code
 * state.json} holds the task at {@link Position.AwaitingApproval} classifies by that position,
 * whatever {@code task.json}'s outcome says (design D8 of make-checkpoint-gate-durable).
 *
 * <p>The visit opening is a fact because it alone separates {@link BranchShape.Answered} from
 * {@link BranchShape.Created} when no round is recorded: a visit a decision opened is answered,
 * whatever older decisions {@code task.json} holds (design D4 of model-task-run-aggregate). A state
 * file that records no visit has its opening read by the adapter's legacy rule, so the classifier
 * never infers it.
 *
 * <p>Implements FR1, FR5 of harden-task-branch-contract; FR1 of fix-claim-epoch-fence; FR11 of
 * make-checkpoint-gate-durable; FR13, NFR-S2 of tighten-spec-contract; FR3, FR4 of
 * model-task-run-aggregate.
 *
 * @param taskEnvelope what the reader found at {@code .gnomish-task/task.json}
 * @param stateEnvelope what the reader found at {@code .gnomish-task/state.json}
 * @param recordedOutcome the terminal outcome {@code task.json} records; {@code NONE} whenever the
 *     task envelope is not readable
 * @param recordedPosition the position {@code state.json} records; empty whenever the state
 *     envelope is absent or not readable
 * @param roundsRecorded whether {@code state.json} records at least one round of the current stage
 * @param visitOpening the event that opened the current stage visit {@code state.json} records;
 *     {@link VisitOpening#UNRECORDED} when it records none (an absent or unreadable state envelope
 *     included), except that a legacy record with no round and a decision recorded reads as
 *     {@link VisitOpening#DECIDED}
 * @param registeredCleanup whether the registered commit is the cleanup commit — the delivery
 *     fact: commits the gnome makes above it, whatever their messages, cannot produce it
 * @param tipRelation where the branch tip stands relative to the registered commit
 */
public record BranchTipFacts(
        EnvelopeStatus taskEnvelope,
        EnvelopeStatus stateEnvelope,
        RecordedTerminal recordedOutcome,
        Optional<Position> recordedPosition,
        boolean roundsRecorded,
        VisitOpening visitOpening,
        boolean registeredCleanup,
        TipRelation tipRelation) {}
