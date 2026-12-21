package com.github.oinsio.gnomish.domain.branch;

import com.github.oinsio.gnomish.domain.engine.TaskRun;
import java.util.Optional;

/**
 * Everything the classifier is allowed to know about one task branch: the status of each envelope
 * and the task run they hold together — all at the task's registered commit, never at the tip
 * (design D13 of tighten-spec-contract) — whether that registered commit is the cleanup commit, and
 * the tip's relation to it. No claim epoch is among them — the stamp on the tip is provenance, not
 * a classification input (fix-claim-epoch-fence FR1). Assembled by the adapter that owns the wire
 * format, over the tip-reader seam — never from a dirty worktree (FR5).
 *
 * <p>The run is the content fact, and the only one (design D19 of model-task-run-aggregate): the
 * classifier asks it where it stands, so no recorded outcome, position, round or visit opening is
 * pulled out of the documents a second time beside the parse a resume uses. Where no run can be
 * built, because {@code state.json} is absent, {@code taskRecordsOutcome} says whether the task
 * record holds an outcome all the same. The adapter builds it
 * through that parse whenever both envelopes are parsed, and only then.
 *
 * <p>A value object, so classification is a pure function of it and the property-based spec can
 * generate every combination (M2).
 *
 * <p>Implements FR1, FR5 of harden-task-branch-contract; FR1 of fix-claim-epoch-fence; FR13, NFR-S2
 * of tighten-spec-contract; FR15, FR16, G8 of model-task-run-aggregate.
 *
 * @param taskEnvelope what the reader found at {@code .gnomish-task/task.json}
 * @param stateEnvelope what the reader found at {@code .gnomish-task/state.json}
 * @param run the task run both envelopes hold together; empty unless both are parsed
 * @param taskRecordsOutcome whether the parsed {@code task.json} records an outcome; false when it
 *     is absent or unreadable. The one fact the classifier needs where no run can be built, a tip
 *     with no {@code state.json} (design D19 as amended 2026-12-20 of model-task-run-aggregate)
 * @param registeredCleanup whether the registered commit is the cleanup commit — the delivery
 *     fact: commits the gnome makes above it, whatever their messages, cannot produce it
 * @param tipRelation where the branch tip stands relative to the registered commit
 */
public record BranchTipFacts(
        EnvelopeStatus taskEnvelope,
        EnvelopeStatus stateEnvelope,
        Optional<TaskRun> run,
        boolean taskRecordsOutcome,
        boolean registeredCleanup,
        TipRelation tipRelation) {}
