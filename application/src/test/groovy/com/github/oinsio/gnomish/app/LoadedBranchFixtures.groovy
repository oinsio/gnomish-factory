package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.RecordedTask
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Path
import java.time.Instant

/** The bundles a resume hands on once the branch of PROJ-1 is loaded, for specs that start behind the load. */
final class LoadedBranchFixtures {

    private LoadedBranchFixtures() {}

    static ResumeBootstrap host(RecordedTask recorded, Path worktree = Path.of('/tmp/unused')) {
        new ResumeBootstrap('PROJ-1', recorded, worktree, new BranchAdoption.AlreadyLocal('PROJ-1'))
    }

    static ContainerResumeBootstrap container(RecordedTask recorded, SandboxRunSupport support) {
        new ContainerResumeBootstrap('PROJ-1', recorded, support, new BranchAdoption.AlreadyLocal('PROJ-1'))
    }

    /** The two documents of one commit, with no base pin and no interrupted round. */
    static RecordedTask documents(RecordedOutcome outcome, EscalationReport lastEscalation = null,
            TaskState state = StartStates.at('build'), boolean pending = false,
            TaskContext context = CheckpointMechanicsFixtures.context()) {
        documents(new TaskRecord(context, 'base-commit', Instant.EPOCH, outcome, lastEscalation, pending,
                BasePin.UNPINNED, []), state)
    }

    static RecordedTask documents(TaskRecord record, TaskState state) {
        new RecordedTask(record, Optional.of(state))
    }
}
