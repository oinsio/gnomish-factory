package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import java.nio.file.Path

/**
 * The faults {@code UnsettledRunExitSpec} injects, each at the production call the review of task
 * 3.1 found a run leaving through with its box neither kept nor disposed (design D15 as amended
 * 2026-11-30 of harden-verification-integrity). Each wraps the real collaborator and breaks one
 * call; every other call reaches the production code.
 */
final class UnsettledExitFaults {

    private UnsettledExitFaults() {}

    /** An exception out of the engine: its workspace port throws once the engine reads it. */
    static final class EngineThrows implements SandboxRunSupport {
        @Delegate
        final SandboxRunSupport real

        EngineThrows(SandboxRunSupport real) {
            this.real = real
        }

        @Override
        Workspace workspace() {
            { Object... ignored ->
                throw new IllegalStateException('the engine broke')
            } as Workspace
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
}
