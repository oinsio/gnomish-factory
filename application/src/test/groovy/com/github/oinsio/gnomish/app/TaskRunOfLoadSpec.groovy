package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification

/**
 * FR14 of model-task-run-aggregate (design D17, task 9.1): a task run is built from what a load
 * already holds, by the run's own constructor and no rule — {@link TaskRecord#run} for the adapter's
 * document, {@link ResumedBranch#run} for a resumed branch — so the two carry every component of
 * the run as the load read it, the mark included.
 */
class TaskRunOfLoadSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'),
    [
        new Decision('keep it', 'build', 'alice', Instant.EPOCH, DecisionScope.TASK)
    ])
    static final EscalationReport EARLIER = new EscalationReport.AttemptsExhausted(3)
    static final RecordedOutcome PAUSED = new RecordedOutcome.Paused('build')

    def "a task record and a state are the run of the same five values, the mark #pending"() {
        given:
        def record = new TaskRecord(CONTEXT, 'base-commit', Instant.EPOCH, PAUSED, EARLIER, pending, BasePin.UNPINNED, [])
        def state = StartStates.at('build')

        expect:
        record.run(state) == new TaskRun(CONTEXT, state, PAUSED, EARLIER, pending)

        where:
        pending << [true, false]
    }

    def "a resumed branch and a state are the run of the same five values, the mark #pending"() {
        given:
        ResumedBranch branch = new ResumeBootstrap('PROJ-1', CONTEXT, PAUSED, EARLIER, Path.of('/tmp/unused'),
                new BranchAdoption.AlreadyLocal('PROJ-1'), 'base-commit', pending, BasePin.UNPINNED)
        def state = StartStates.at('build')

        expect:
        branch.run(state) == new TaskRun(CONTEXT, state, PAUSED, EARLIER, pending)

        where:
        pending << [true, false]
    }
}
