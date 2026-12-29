package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.killpoint.TakeKillPointWorld
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.status.RecordedTaskReport
import com.github.oinsio.gnomish.status.StatusLawReading
import java.nio.file.Path

/**
 * The three readings of a task's transition counts, asserted to be one (design D16 of
 * add-signal-transitions): what the branch at origin records, what the status shows, and what the run a
 * resume loads starts from.
 */
final class TransitionCountReadings {

    private TransitionCountReadings() {}

    /** The counts of a taken task, the run being the one the next instance's resume loads. */
    static Map<String, Object> counted(TakeKillPointWorld world) {
        def history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
        def loaded = world.secondRoutes.load.call(world.takeOrder()).state() as TaskState
        assert loaded.transitions() == history.state(history.tip()).transitions(): 'the run starts from other counts than origin records'
        counted(world.repoDir, world.taskId, world.definition, loaded)
    }

    /** The counts and the visit {@code recorded} holds, once the status is seen to show the same. */
    static Map<String, Object> counted(Path repo, String taskId, PipelineDefinition law, TaskState recorded) {
        def found = TaskGitFixture.realClaimless().branches().readState(repo, taskId) as BranchStateResult.Found
        def report = RecordedTaskReport.of(found.record(), found.state(), new StatusLawReading.OfRun(law))
        def counts = [perRule: recorded.transitions().perRule(), task: recorded.transitions().task(),
            lifetime: recorded.transitions().lifetime(), visit: recorded.visit()]
        assert [perRule: report.standing().rules().collectEntries {
                [(it.rule()): it.count()]
            }, task: report.standing().taskCount(), lifetime: report.standing().lifetime(), visit: report.visit()] == counts
        counts
    }
}
