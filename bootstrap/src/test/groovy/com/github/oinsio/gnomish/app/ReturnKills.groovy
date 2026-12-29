package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.nio.file.Path

/**
 * The kill window of a {@code run --resume} that returned a task, with a reply or with none, or that
 * approved its gate: the commit of the return is on the branch and nothing after it happened. {@link RunKills} holds the windows of a park.
 */
final class ReturnKills {

    private ReturnKills() {}

    /**
     * Host: {@code git} whose lifecycle store dies right after the commit of a return, with a
     * reply or with none, or of an approval, before any round (FR7 of make-checkpoint-gate-durable).
     */
    static TaskGit killedAfterReturn(TaskGit git) {
        def store = new WrappedStoreGit(git.store(), { TaskLifecycleStore inner ->
            new KilledAfterReturnStore(inner)
        })
        new TaskGit(store, git.branches(), git.worktrees(), git.midRoundPush(), git.baseRefs(), git.epochs())
    }

    /** Container: supports from {@code inner} that die as {@link #killedAfterReturn(TaskGit)} does. */
    static ContainerSupportFactory killedAfterReturn(ContainerSupportFactory inner) {
        { Path cloneDir, String taskId, PipelineDefinition definition, List<String> scrub ->
            new KilledAfterReturnSupport(inner.create(cloneDir, taskId, definition, scrub))
        } as ContainerSupportFactory
    }

    /** The task store with its lifecycle store wrapped by {@code wrap}. */
    private static final class WrappedStoreGit implements TaskStoreGit {
        @Delegate
        private final TaskStoreGit inner
        private final Closure<TaskLifecycleStore> wrap

        WrappedStoreGit(TaskStoreGit inner, Closure<TaskLifecycleStore> wrap) {
            this.inner = inner
            this.wrap = wrap
        }

        @Override
        TaskLifecycleStore taskRepository(RegisteredClone clone) {
            wrap.call(inner.taskRepository(clone))
        }
    }

    private static final class KilledAfterReturnStore implements TaskLifecycleStore {
        @Delegate
        private final TaskLifecycleStore inner

        KilledAfterReturnStore(TaskLifecycleStore inner) {
            this.inner = inner
        }

        @Override
        RunChange apply(String taskId, RunCommand command) {
            def answer = inner.apply(taskId, command)
            boolean returned = command instanceof RunCommand.ReturnWithoutReply || command instanceof RunCommand.ReturnWithReply
                    || command instanceof RunCommand.Approve
            if (returned && answer instanceof RunChange.Applied) {
                throw new RunKills.SimulatedKill('after the commit of the return, before any round')
            }
            answer
        }
    }

    private static final class KilledAfterReturnSupport implements SandboxRunSupport {
        @Delegate
        private final SandboxRunSupport inner

        KilledAfterReturnSupport(SandboxRunSupport inner) {
            this.inner = inner
        }

        @Override
        TaskLifecycleStore taskRepository() {
            new KilledAfterReturnStore(inner.taskRepository())
        }
    }
}
