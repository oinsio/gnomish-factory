package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * FR9, FR12, D3 of add-tracker-port (task 5.6): {@link TakeResumeRunner#appendDecision} followed by
 * {@link TakeResumeRunner#resumeDecided} — the already-collected human reply is appended through
 * the return with a reply the git task repository applies (resetting {@code outcome} to null in the
 * same durable write, FR12), the attempt counter is reset to 0 with an empty attempt history by the
 * task run inside that write (design D17 of model-task-run-aggregate, as for {@code
 * EscalationResume#resume}), and the engine then runs exactly once, from the applied run, with no
 * console dialog. The escalated state each feature records is the state its tip records, since the
 * write reads the tip. The two are separate calls because the tracker acknowledge belongs
 * between them (FR12 of harden-task-branch-contract).
 */
class TakeResumeRunnerWithDecisionSpec extends TakeResumeSpecBase {

    // FR12: the decision is appended via GitTaskRepository#apply — durably recorded on
    // the branch, findable in a historical task.json blob (the terminal Completed commit's FR15
    // cleanup removes .gnomish-task/ from the tip, so history must be searched, mirroring
    // GitResumeOutcomeSpec's own escalation-resume assertion).
    def "an ESCALATION resume appends the decision text durably via GitTaskRepository"() {
        given: 'a task escalated after one persisted round, needing a human decision'
        def taskId = 'PROJ-1'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        def burned = new TaskState(afterRound.position(), StageVisit.first(), 1, [], afterRound.totals(), ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, burned)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalatedState = RoundStates.withRound(burned, new AttemptKey(taskId, 'build', 0))
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)

        when:
        def decided = (runner.appendDecision(bootstrap, escalatedState, 'go ahead', RuleFreeLaw.DEFINITION) as RunChange.Applied).run()
        runner.resumeDecided(
                resumeOrder(pipeline(), taskId), bootstrap, decided.context(), decided.state())

        then: 'the answered decision text was committed via GitTaskRepository#apply'
        def historicalTaskJsons = gitOutput(cloneDir, 'log', "gnomish/${taskId}", '--format=%H')
                .lines()
                .findAll {
                    gitExitCode(cloneDir, 'show', "${it}:.gnomish-task/task.json") == 0
                }
                .collect {
                    gitOutput(cloneDir, 'show', "${it}:.gnomish-task/task.json")
                }
        historicalTaskJsons.any { it.contains('go ahead') }

        and: 'the decision is attributed to "tracker", not "operator" (design note: reply channel)'
        historicalTaskJsons.any { it.contains('"tracker"') }

        and: 'the decision records the AtStage position name, not a null stage'
        historicalTaskJsons.any { it.contains('"build"') }
    }

    // FR9, D3: the attempt counter is reset to 0 (with an empty attempt history) before the
    // engine resumes — the same transition EscalationResume#resume's write applies for a manual-run
    // --decision resume. Proven indirectly: an attempt limit of 1 would otherwise immediately
    // re-escalate as AttemptsExhausted; instead the reset state lets the single-stage pipeline run
    // to completion.
    def "an ESCALATION resume resets the attempt counter so a previously-exhausted stage can run again"() {
        given: 'a stage with attempt limit 1, already exhausted (attemptsUsed == 1) before resume'
        def taskId = 'PROJ-2'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        def burned = new TaskState(afterRound.position(), StageVisit.first(), 1, [], afterRound.totals(), ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, burned)
        def exhaustedState = RoundStates.withRound(burned, new AttemptKey(taskId, 'build', 0))
        def report = new EscalationReport.AttemptsExhausted(1)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(exhaustedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        def limitOnePipeline = new PipelineDefinition('1', new AutonomyLimits(1), [stage()])

        when:
        def decided = (runner.appendDecision(bootstrap, exhaustedState, 'try again', RuleFreeLaw.DEFINITION) as RunChange.Applied).run()
        def result = runner.resumeDecided(
                resumeOrder(limitOnePipeline, taskId), bootstrap, decided.context(), decided.state())

        then: 'the run reached completion rather than re-escalating immediately as AttemptsExhausted'
        result instanceof TakeResult.Delivered
    }

    // FR9, FR12: an ESCALATION-park resume runs the engine exactly once (no dialog) and maps a
    // fresh Completed outcome to Delivered.
    def "an ESCALATION resume runs the engine once and maps a Completed outcome to Delivered"() {
        given:
        def taskId = 'PROJ-3'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        def burned = new TaskState(afterRound.position(), StageVisit.first(), 1, [], afterRound.totals(), ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, burned)
        def escalatedState = RoundStates.withRound(burned, new AttemptKey(taskId, 'build', 0))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)

        when:
        def decided = (runner.appendDecision(bootstrap, escalatedState, 'go ahead', RuleFreeLaw.DEFINITION) as RunChange.Applied).run()
        def result = runner.resumeDecided(
                resumeOrder(pipeline(), taskId), bootstrap, decided.context(), decided.state())

        then:
        result instanceof TakeResult.Delivered
    }
}
