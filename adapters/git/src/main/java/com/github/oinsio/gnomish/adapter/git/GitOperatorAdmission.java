package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmissionGit;
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier;
import com.github.oinsio.gnomish.domain.engine.RunState;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.StaleTipException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The operator's admission over the clone (design D27 of harden-verification-integrity): one
 * reading of the pair per pass, classified ({@link RefTipSource#of}) and, for a {@link
 * BranchShape.ForeignRange}, judged ({@link LifecycleRange#judged(String, TaskLifecycleEvent,
 * RegisterReading)}) and closed by the lifecycle writer of the objects-built repository with no tree
 * edit ({@link TaskLifecycleCommitWriter#commit}, event {@link TaskLifecycleEvent#ADMITTED}), the
 * branch and the register moving in one ref transaction through the pair's owner; then the pair is
 * pushed ({@link ClosingPush}). No worktree is read or written, in either mode.
 *
 * <p>Claimless by construction: the writer stamps no epoch ({@link ClaimEpochSource#NONE}) and the
 * command has no tenure to discard anything under. A pass whose transaction lost the
 * compare-and-swap reads the pair again; a bounded number of losses is a second writer, and the
 * command stops rather than guess. The answer names the commit the write returned, and the pair is
 * not read again to learn it, because another writer may have moved the branch since (design D5 of
 * fix-torn-pair-read).
 *
 * <p>Crash consistency: objects first, one ref transaction, then the push. A kill before the
 * transaction leaves the foreign range, and the command run again repeats; after it the branch is
 * the parked shape it had, so a second run lands nothing and only pushes the pair ({@link
 * OperatorAdmission.NothingAbove}).
 *
 * <p>Implements FR22 of harden-verification-integrity; FR16 of model-task-run-aggregate; FR6,
 * FR10 of fix-torn-pair-read.
 */
public final class GitOperatorAdmission implements OperatorAdmissionGit {

    private static final int PASSES = 3;
    private static final TaskLifecycleEvent EVENT = TaskLifecycleEvent.ADMITTED;

    private final GitRunner runner;
    private final InstantSource clock;
    private final BranchTipFactsReader facts = new BranchTipFactsReader();
    private final BranchShapeClassifier classifier = new BranchShapeClassifier();

    /**
     * @param runner the git subprocess runner; never null
     * @param clock the time the admission commit is stamped with; never null
     */
    public GitOperatorAdmission(GitRunner runner, InstantSource clock) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public OperatorAdmission admit(Path cloneDir, String taskId) {
        var range = new LifecycleRange(runner, cloneDir);
        var push = new OriginDelivery(runner, cloneDir);
        for (int pass = 1; pass <= PASSES; pass++) {
            RegisterReading reading = LifecycleRange.read(runner, cloneDir, taskId, EVENT);
            BranchShape shape = classifier.classify(facts.read(RefTipSource.of(runner, cloneDir, reading)));
            switch (stepFor(shape)) {
                case ADMIT -> {
                    var foreign = (BranchShape.ForeignRange) shape;
                    LifecycleRange.Closing closing;
                    try {
                        closing = range.judged(taskId, EVENT, reading);
                    } catch (RoundBoundaryViolationException violation) {
                        return new OperatorAdmission.RangeRefused(
                                foreign.register(), foreign.tip(), refsOf(taskId), violation.reason());
                    }
                    Optional<ObjectId> admission = landed(cloneDir, taskId, closing);
                    if (admission.isPresent()) {
                        return new OperatorAdmission.Admitted(
                                foreign.register(),
                                foreign.tip(),
                                admission.get().hex(),
                                push.deliver(taskId));
                    }
                }
                case NOTHING_ABOVE -> {
                    return new OperatorAdmission.NothingAbove(shape, reading.tip(), push.deliver(taskId));
                }
                case NOT_AWAITING -> {
                    return new OperatorAdmission.NotAwaiting(shape);
                }
            }
        }
        throw new GitTaskRepositoryException(
                taskId,
                EVENT,
                "admitting the foreign range",
                UntrustedText.factory("the pair moved under every one of " + PASSES + " passes"));
    }

    /** What the admission does with a shape it read. */
    enum Step {
        /** A foreign range: judge it and land the admission commit. */
        ADMIT,
        /**
         * A task awaiting a human, or whose run was aborted, with nothing above its register: deliver
         * the pair, admit nothing.
         */
        NOTHING_ABOVE,
        /** Anything else: no admission is the way through, and nothing is pushed. */
        NOT_AWAITING
    }

    /** The step for {@code shape}: the one decision over the closed set, with no default arm. */
    static Step stepFor(BranchShape shape) {
        return switch (shape) {
            case BranchShape.ForeignRange _ -> Step.ADMIT;
            // The three run states a foreign range stands on: an aborted run takes the step of a
            // parked one (design D19 of model-task-run-aggregate).
            case BranchShape.Run(RunState.Parked()),
                    BranchShape.Run(RunState.Aborted()),
                    BranchShape.Run(RunState.AwaitingApproval()) -> Step.NOTHING_ABOVE;
            // Every other shape awaits no human, or is quarantined for another reason.
            case BranchShape.Run(RunState.Created()),
                    BranchShape.Run(RunState.InProgress()),
                    BranchShape.Run(RunState.Answered()),
                    BranchShape.Run(RunState.CompletedUncleaned()),
                    BranchShape.Bare(),
                    BranchShape.Delivered(),
                    BranchShape.Unregistered _,
                    BranchShape.UnsupportedVersion _,
                    BranchShape.Corrupt _,
                    BranchShape.Unknown _ -> Step.NOT_AWAITING;
        };
    }

    /** Lands the admission commit and returns it; empty when another writer moved the pair since the reading. */
    private Optional<ObjectId> landed(Path cloneDir, String taskId, LifecycleRange.Closing closing) {
        var writer = new TaskLifecycleCommitWriter(
                GitObjects.open(
                        cloneDir.resolve(".git"),
                        Path.of(Objects.requireNonNull(System.getProperty("java.io.tmpdir")))),
                TaskLifecycleCommitWriter.FACTORY_IDENTITY,
                clock.instant(),
                ClaimEpochSource.NONE);
        try {
            return Optional.of(writer.commit(taskId, List.of(), EVENT, closing));
        } catch (GitTaskRepositoryException e) {
            if (e.getCause() instanceof StaleTipException) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** The pair's names from their owners, for the command the refusal's line prints. */
    private static OperatorAdmission.PairRefs refsOf(String taskId) {
        return new OperatorAdmission.PairRefs(
                TaskBranchRefs.head(taskId), FactoryRegisterRefs.of(taskId).name());
    }
}
