package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import java.nio.file.Path

/**
 * The death of an instance at the moment its engine opens a stage's round: whatever the pickup writes
 * before a round is on the branch, and the round itself left nothing (NFR-R1, NFR-R2 of
 * add-signal-transitions). A pickup that dies here can be run again over the tip it left, which is how
 * a spec asks whether a second recovery pass writes anything. {@link RunKills} holds the windows of a
 * park, {@link ReturnKills} the one after a return.
 */
final class RoundKills {

    private RoundKills() {}

    /** The process death, carried as an {@link Error} so no production catch absorbs it; it names the stage about to run. */
    static final class KilledBeforeRound extends Error {
        final String stage

        KilledBeforeRound(String stage) {
            super("simulated kill before the round of ${stage}")
            this.stage = stage
        }
    }

    /** Host: {@code git} whose rounds die as they open; nothing else changes. */
    static TaskGit killedBeforeRound(TaskGit git) {
        new TaskGit(git.store(), git.branches(), git.worktrees(), new DyingHostRounds(git.midRoundPush()), git.baseRefs(), git.epochs())
    }

    /** Container: supports from {@code inner} whose rounds die as they open. */
    static ContainerSupportFactory killedBeforeRound(ContainerSupportFactory inner) {
        { Path cloneDir, String taskId, PipelineDefinition definition, List<String> scrub ->
            new DyingRoundsSupport(inner.create(cloneDir, taskId, definition, scrub))
        } as ContainerSupportFactory
    }

    private static final class DyingHostRounds implements HostGitRounds {
        @Delegate
        private final HostGitRounds inner

        DyingHostRounds(HostGitRounds inner) {
            this.inner = inner
        }

        @Override
        RoundEnvironmentSource decorate(RoundEnvironmentSource host, CurrentRound rounds) {
            new DyingRounds(inner.decorate(host, rounds))
        }
    }

    private static final class DyingRoundsSupport implements SandboxRunSupport {
        @Delegate
        private final SandboxRunSupport inner

        DyingRoundsSupport(SandboxRunSupport inner) {
            this.inner = inner
        }

        @Override
        SandboxRunPieces pieces(PendingVerification pending, EnvironmentLaw law) {
            def live = inner.pieces(pending, law)
            new SandboxRunPieces(new DyingRounds(live.executorRounds()), live.checkEnvironments(), live.freshBoxes(), live.attemptReader(),
                    live.attemptDelivery(), live.rounds(), live.pendingVerification(), live.diskProbe(), live.attemptClone())
        }
    }

    private static final class DyingRounds implements RoundEnvironmentSource {
        @Delegate
        private final RoundEnvironmentSource inner

        DyingRounds(RoundEnvironmentSource inner) {
            this.inner = inner
        }

        @Override
        Round openRound(StageExecutor.Request request) {
            throw new KilledBeforeRound(request.stage().name())
        }
    }
}
