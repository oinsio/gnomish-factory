package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.check.http.HttpRunContext
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.StatusSnapshotHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * NFR-S2, D5 of add-plugin-architecture: the run's answer to the engine-defined interpolation
 * allowlist. The task id is the tracker's own, the branch is derived by the same sanitizer every
 * other component derives it with, and the stage name is read live — one client serves a whole run,
 * so a captured name would address the stage the run started at.
 */
class RunCheckRunContextSpec extends Specification {

    private static final TaskContext TASK = new TaskContext('PROJ-42', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    private static StatusSnapshotHolder holderAt(String stage) {
        new StatusSnapshotHolder(StartStates.at(stage))
    }

    def "supplies the task id and the branch derived from it"() {
        given:
        def context = RunCheckRunContext.of(TASK, holderAt('implement'))

        expect:
        context.value(HttpRunContext.TASK_ID).get() == 'PROJ-42'
        context.value(HttpRunContext.TASK_BRANCH).get() == 'gnomish/PROJ-42'
    }

    def "reads the stage name live, as the position moves"() {
        given:
        def holder = holderAt('implement')
        def context = RunCheckRunContext.of(TASK, holder)

        expect:
        context.value(HttpRunContext.STAGE_NAME).get() == 'implement'

        when:
        holder.updateState(StartStates.at('review'))

        then:
        context.value(HttpRunContext.STAGE_NAME).get() == 'review'
    }

    // NFR-S2: at the pipeline's end nothing is under verification, so the lookup is empty and a check
    //     interpolating the stage name fails closed rather than addressing a placeholder.
    def "supplies no stage name past the end of the pipeline"() {
        given:
        def holder = holderAt('implement')
        holder.updateState(StartStates.inFirstVisit(new Position.PipelineEnd(), 0, [], StartStates.at('x').totals(), ExecutorVersions.none()))

        expect:
        RunCheckRunContext.of(TASK, holder).value(HttpRunContext.STAGE_NAME).isEmpty()
    }

    // FR1 of make-checkpoint-gate-durable: at a gate the stage already passed and nothing is under
    //     verification, so the lookup is empty — fail closed, as past the pipeline's end.
    def "supplies no stage name while the task is held at a gate"() {
        given:
        def holder = holderAt('implement')
        holder.updateState(StartStates.inFirstVisit(new Position.AwaitingApproval('release'), 0, [], StartStates.at('x').totals(), ExecutorVersions.none()))

        expect:
        RunCheckRunContext.of(TASK, holder).value(HttpRunContext.STAGE_NAME).isEmpty()
    }

    // The allowlist is closed: a name outside it is not a lookup this context can answer.
    def "supplies nothing for a name outside the allowlist"() {
        expect:
        RunCheckRunContext.of(TASK, holderAt('implement')).value('env.SONAR_TOKEN').isEmpty()
    }
}
