package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefusal
import com.github.oinsio.gnomish.app.port.git.BaseRemedy
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.ResumeBaseOutcome
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path

/**
 * The faults {@code UnsettledRunExitSpec} injects, each at the production call the review of task
 * 3.1 found a run leaving through with its box neither kept nor disposed (design D15 as amended
 * 2026-11-30 of harden-verification-integrity). Each wraps the real collaborator and breaks one
 * call; every other call reaches the production code.
 */
final class UnsettledExitFaults {

    private UnsettledExitFaults() {}

    /**
     * An exception out of the engine: the round runs in its box, and the round's identity throws when
     * the engine takes the round's token to shape it — outside every catch of the engine, so the
     * exception leaves {@code Engine.run} and the execution around it.
     */
    static final class EngineThrows implements SandboxRunSupport {
        @Delegate
        final SandboxRunSupport real

        EngineThrows(SandboxRunSupport real) {
            this.real = real
        }

        @Override
        SandboxRunPieces pieces(PendingVerification pending, EnvironmentLaw law) {
            def p = real.pieces(pending, law)
            def source = p.executorRounds()
            def broken = {
                throw new IllegalStateException('the engine broke')
            } as RoundIdentity
            def rounds = [
                openRound: { StageExecutor.Request r -> source.openRound(r) },
                continueRound: { StageExecutor.Request r ->
                    source.continueRound(r)
                },
                identity: { broken },
            ] as RoundEnvironmentSource
            new SandboxRunPieces(rounds, p.checkEnvironments(), p.freshBoxes(), p.attemptReader(),
                    p.attemptDelivery(), p.rounds(), p.pendingVerification(), p.diskProbe(), p.attemptClone())
        }
    }

    /**
     * Every round write lands: the scripted daemon brings no harvest back, so without this the run
     * aborts at its first persist and never reaches the exits a durable round leads to.
     */
    static final class PersistLands implements SandboxRunSupport {
        @Delegate
        final SandboxRunSupport real

        PersistLands(SandboxRunSupport real) {
            this.real = real
        }

        @Override
        AttemptPersistence persistence() {
            [persist: { String t, s, trace -> }, persistPending: { String t, s -> }] as AttemptPersistence
        }
    }

    /** A failed {@code recordAborted} before the keep: the round's persist throws, so the engine aborts. */
    static final class RecordAbortedThrows implements SandboxRunSupport {
        @Delegate
        final SandboxRunSupport real

        RecordAbortedThrows(SandboxRunSupport real) {
            this.real = real
        }

        @Override
        AttemptPersistence persistence() {
            { Object... ignored ->
                throw new IllegalStateException('the round could not be persisted')
            } as AttemptPersistence
        }

        @Override
        void recordAborted(TaskOutcome.Aborted outcome) {
            throw new IllegalStateException('the aborted outcome could not be recorded')
        }
    }

    /**
     * An exception out of {@code GitFreshTaskSupport.createdBranch}: the branch adoption throws once
     * the first box exists, as a branch that left the clone between its creation and its adoption.
     */
    static final class AdoptionThrowsAfterBox implements TaskBranchGit {
        @Delegate
        final TaskBranchGit real
        final Closure<Boolean> boxExists

        AdoptionThrowsAfterBox(TaskBranchGit real, Closure<Boolean> boxExists) {
            this.real = real
            this.boxExists = boxExists
        }

        @Override
        BranchAdoption adopt(Path cloneDir, String taskId, BranchLocation location) {
            if (boxExists()) {
                throw new IllegalStateException('the branch is not in this clone right after its creation')
            }
            real.adopt(cloneDir, taskId, location)
        }
    }

    /** The resume's law binding: the pinned ref is refused (a park) or its remote never answers (a release). */
    static final class LawUnresolved implements BaseRefGit {
        @Delegate
        final BaseRefGit real
        final boolean refused

        LawUnresolved(BaseRefGit real, boolean refused) {
            this.real = real
            this.refused = refused
        }

        @Override
        ResumeBaseOutcome resolveForResume(Path cloneDir, String ref, BaseRefKind kind) {
            refused
                    ? new ResumeBaseOutcome.Refused(new BaseRefusal(UntrustedText.factory('the pinned ref resolves nowhere'), new BaseRemedy.Replace()))
                    : new ResumeBaseOutcome.Unavailable(UntrustedText.factory('the remote never answered'))
        }
    }

    /**
     * An exception out of a check's binding between its box's creation and its guarded release: the
     * check's fresh box is created through the production source, and the binding throws before it
     * hands the box on. The round's writes land ({@link PersistLands}), so the run reaches its check.
     */
    static final class CheckBindingThrows implements SandboxRunSupport {
        @Delegate
        final SandboxRunSupport real

        CheckBindingThrows(SandboxRunSupport real) {
            this.real = new PersistLands(real)
        }

        @Override
        SandboxRunPieces pieces(PendingVerification pending, EnvironmentLaw law) {
            def p = real.pieces(pending, law)
            def checks = new CheckEnvironmentSource() {
                        @Override
                        CheckEnvironmentSource.Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
                            p.checkEnvironments().acquire(check, workspace)
                            throw new IllegalStateException('the check binding broke')
                        }

                        /** The chain's end reaches the real source, which disposes the box it holds. */
                        @Override
                        void chainEnded(AttemptKey key) {
                            p.checkEnvironments().chainEnded(key)
                        }

                        @Override
                        List<Denial> heldBoxDenials() {
                            p.checkEnvironments().heldBoxDenials()
                        }
                    }
            new SandboxRunPieces(p.executorRounds(), checks, p.freshBoxes(), p.attemptReader(),
                    p.attemptDelivery(), p.rounds(), p.pendingVerification(), p.diskProbe(), p.attemptClone())
        }
    }
}
