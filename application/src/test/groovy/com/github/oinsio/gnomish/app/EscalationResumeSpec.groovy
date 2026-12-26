package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.console.DialogConsole
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.app.port.console.ConsoleIO
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * FR3, FR4 of make-run-headless (design D2, D7): the one place a {@code run} resume decision becomes
 * a {@code Resumption}. The table runs every report kind with and without a decision: a decision is
 * appended and the attempts reset; no decision resets the attempts alone; a {@code DecisionNeeded}
 * without one restates the question and refuses; a {@code PipelineMismatch} is an internal error
 * either way. The class never reads the console — a read fails the spec.
 *
 * <p>The return is applied through a repository double whose {@code apply} asks the task run, as
 * the real write does (design D17 as amended of model-task-run-aggregate): the resumption is the
 * applied run's, and a refusal or a restated question lands no commit.
 */
class EscalationResumeSpec extends Specification {

    private static final Instant NOW = Instant.parse('2026-10-06T10:00:00Z')
    private static final TaskContext CONTEXT =
    new TaskContext('manual-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    /** Two attempts burned at `build`: the reset has something to undo. */
    private static final TaskState BURNED = StartStates.inFirstVisit(new Position.AtStage('build'), 2, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
    private static final TerminalOutcomeRender.ReturnPath RETURN_PATH =
    new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-1')

    private static final EscalationReport ATTEMPTS_EXHAUSTED = new EscalationReport.AttemptsExhausted(3)
    private static final EscalationReport DECISION_NEEDED =
    new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), [
        UntrustedText.agent('postgres'),
        UntrustedText.agent('sqlite')
    ])
    private static final EscalationReport CANNOT_VERIFY = new EscalationReport.CannotVerify(
    new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
    UntrustedText.subprocess('timeout'), UntrustedText.subprocess('trace'))
    private static final EscalationReport PIPELINE_MISMATCH =
    new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage')))
    private static final EscalationReport CANNOT_EXECUTE =
    new EscalationReport.CannotExecute(UntrustedText.subprocess('agent crashed'), [])

    /** FR6: no path of a resume may read stdin. */
    private ScriptedConsoleIO io = new ScriptedConsoleIO() {
        @Override
        String readLine() {
            throw new AssertionError('EscalationResume read the console')
        }
    }
    private EscalationResume resume = new EscalationResume(
    new DialogConsole(io), Clock.fixed(NOW, ZoneOffset.UTC), RETURN_PATH)

    // Scenario: cli/manual-run / Decision-carrying resume
    // Scenario: cli/manual-run / Empty decision retries after an environment fix
    def "FR3, FR4: #report.class.simpleName with decision #decision resumes with attempts reset and the decision #appended"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, report)

        when:
        def resumption = resume.resume(RunRepositoryDouble.escalated(escalated), escalated, decision, RuleFreeLaw.DEFINITION)

        then: 'the state keeps its position, with the attempts reset, in the visit the decision or the bare return opens'
        resumption.state() == (decision == null ? BURNED.resumed() : BURNED.decided())
        resumption.state().visit().opening() == (decision == null ? VisitOpening.RESUMED : VisitOpening.DECIDED)
        resumption.state().attemptsUsed() == 0
        resumption.state().position() == new Position.AtStage('build')

        and: 'the context carries the decision exactly when one was given'
        resumption.context().decisions().size() == (decision == null ? 0 : 1)
        decision == null || resumption.context().decisions().first() ==
                new Decision(decision, 'build', 'operator', NOW, report == DECISION_NEEDED ? report : null, DecisionScope.TASK)
        resumption.context().taskId() == CONTEXT.taskId()

        and: 'nothing is printed on the way through'
        io.printed.isEmpty()

        where:
        report | decision
        ATTEMPTS_EXHAUSTED | 'patch in place'
        ATTEMPTS_EXHAUSTED | null
        DECISION_NEEDED | 'use postgres'
        CANNOT_VERIFY | 'network is back'
        CANNOT_VERIFY | null
        CANNOT_EXECUTE | 'agent reinstalled'
        CANNOT_EXECUTE | null

        appended = decision == null ? 'absent' : 'appended'
    }

    // FR9 of extract-agent-round-runner: the decision records the question and options of the
    //     escalated report it consumes, as they were minted
    def "a decision answering a DecisionNeeded records its question and options"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, DECISION_NEEDED)

        when:
        def resumption = resume.resume(RunRepositoryDouble.escalated(escalated), escalated, 'use postgres', RuleFreeLaw.DEFINITION)

        then:
        def answers = resumption.context().decisions().last().answers()
        answers.question() == UntrustedText.agent('which database?')
        answers.options() == [
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ]
    }

    // FR1 of make-checkpoint-gate-durable: the decision is scoped to the stage the position names,
    //     and to none past the pipeline's end. At a gate the run refuses the reply (below); the
    //     scope a gate names is DecisionBuilderSpec's.
    def "the decision is scoped to the stage #position names"() {
        given:
        def escalated = new TaskOutcome.Escalated(
                StartStates.inFirstVisit(position, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()), CONTEXT, ATTEMPTS_EXHAUSTED)

        when:
        def resumption = resume.resume(RunRepositoryDouble.escalated(escalated), escalated, 'go on', RuleFreeLaw.DEFINITION)

        then:
        resumption.context().decisions() == [
            new Decision('go on', stage, 'operator', NOW, DecisionScope.TASK)
        ]

        where:
        position | stage
        new Position.AtStage('build') | 'build'
        new Position.PipelineEnd() | null
    }

    // FR9, G5 of model-task-run-aggregate (the state table's note of 2026-12-19): a gate asks no
    //     question, so a reply on the escalation a gate carries is the write's refusal, and nothing lands
    def "a decision on an escalation recorded at a gate is refused by the write, and nothing lands"() {
        given:
        def escalated = new TaskOutcome.Escalated(
                StartStates.inFirstVisit(new Position.AwaitingApproval('release'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()),
                CONTEXT, ATTEMPTS_EXHAUSTED)
        def repository = RunRepositoryDouble.escalated(escalated)

        when:
        resume.resume(repository, escalated, 'go on', RuleFreeLaw.DEFINITION)

        then:
        thrown(ResumedWriteRefusedException)
        repository.commits == 0
        io.printed.isEmpty()
    }

    def "FR4: a DecisionNeeded without a decision restates the question with the return path and refuses"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, DECISION_NEEDED)
        def repository = RunRepositoryDouble.escalated(escalated)

        when:
        resume.resume(repository, escalated, null, RuleFreeLaw.DEFINITION)

        then: 'the refusal carries the recorded escalation for the exit boundary'
        def refused = thrown(DecisionRequiredException)
        refused.outcome().is(escalated)
        refused.stopRecord() ==
                'task manual-1 still needs a decision; To continue: gnomish run --dir=/work/clone --resume=manual-1 [--decision="..."]'

        and: 'the question, the options and the return-path line are printed once, and nothing else'
        io.printed == [
            TerminalOutcomeRender.escalated(DECISION_NEEDED, RETURN_PATH) + ConsoleIO.LINE_END
        ]
        io.printed.first().contains('which database?')
        io.printed.first().contains('postgres')

        and: 'FR4: nothing is written'
        repository.commits == 0
    }

    // D11 of add-signal-transitions: a stopped transition is still asked without a decision
    // Scenario: pipeline/stage-engine / A bare return of a stopped transition leaves the question open
    def "a stopped transition without a decision restates its report with the Signal: lines a human may give, and refuses"() {
        given:
        def report = TransitionStoppedRenderSpec.STOPPED
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, report)
        def repository = RunRepositoryDouble.escalated(escalated)

        when:
        resume.resume(repository, escalated, null, TransitionStoppedRenderSpec.LAW)

        then:
        def refused = thrown(DecisionRequiredException)
        refused.outcome().is(escalated)

        and: 'the report, the signals and the return-path line are printed once, and nothing else'
        io.printed == [
            TerminalOutcomeRender.escalated(report, TransitionStoppedRenderSpec.LAW, RETURN_PATH) + ConsoleIO.LINE_END
        ]
        io.printed.first().startsWith('Transition stopped: the rule limit (5) is reached.\nRule: stage build, signal again\n')
        io.printed.first().contains('\nSignal: again\nSignal: rework\nTo continue: gnomish run')

        and: 'nothing is written'
        repository.commits == 0
    }

    def "a PipelineMismatch cannot be resumed by any decision (#decision): it is an internal error"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, PIPELINE_MISMATCH)
        def repository = RunRepositoryDouble.escalated(escalated)

        when:
        resume.resume(repository, escalated, decision, RuleFreeLaw.DEFINITION)

        then:
        def ex = thrown(InternalErrorException)
        ex.message.contains('stale-stage')
        io.printed.isEmpty()
        repository.commands.isEmpty()

        where:
        decision << ['anything', null]
    }

    // FR7, FR8 of make-checkpoint-gate-durable (design D4): the return lands as exactly one
    //     lifecycle commit — the decision commit with a decision, the resumed commit without one —
    //     carrying the reset state, never a reset held in memory alone
    // Scenario: cli/manual-run / Resume of an escalated task
    def "FR7: resume writes the #write commit for decision #decision, once"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, ATTEMPTS_EXHAUSTED)
        def repository = RunRepositoryDouble.escalated(escalated)

        when:
        def resumption = resume.resume(repository, escalated, decision, RuleFreeLaw.DEFINITION)

        then: 'one command, the one of the return, and one commit'
        repository.commands == (appends == 1
                ? [
                    new RunCommand.ReturnWithReply(new Decision('patch in place', 'build', 'operator', NOW, DecisionScope.TASK), RuleFreeLaw.DEFINITION)
                ]
                : [
                    new RunCommand.ReturnWithoutReply()
                ])
        repository.commits == 1

        and: 'the commit carries the reset state the engine continues from'
        repository.run.state() == (resumes == 1 ? BURNED.resumed() : BURNED.decided())
        repository.run.outcome() == null
        resumption.state() == repository.run.state()
        resumption.context() == repository.run.context()

        where:
        decision | appends | resumes
        'patch in place' | 1 | 0
        null | 0 | 1

        write = decision == null ? 'resumed' : 'decision'
    }

    // FR14 of model-task-run-aggregate (design D17): a refusal arrives as the exception the write throws
    def "a tip that no longer records the outcome refuses the return: the write's refusal, nothing landed"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, ATTEMPTS_EXHAUSTED)
        def repository = new RunRepositoryDouble(new TaskRun(CONTEXT, BURNED, null, ATTEMPTS_EXHAUSTED, false))

        when:
        resume.resume(repository, escalated, decision, RuleFreeLaw.DEFINITION)

        then:
        thrown(ResumedWriteRefusedException)
        repository.commits == 0
        io.printed.isEmpty()

        where:
        decision << ['patch in place', null]
    }

    // Design D17 as amended of model-task-run-aggregate: Unchanged cannot arise for a return, and
    //     a refusal is thrown by the write, never returned
    def "an answer a return cannot have (#answer.class.simpleName) is an internal fault"() {
        given:
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, ATTEMPTS_EXHAUSTED)
        def repository = Stub(TaskRepository) {
            apply('manual-1', _) >> answer
        }

        when:
        resume.resume(repository, escalated, null, RuleFreeLaw.DEFINITION)

        then:
        def fault = thrown(IllegalStateException)
        fault.message.contains('manual-1')
        fault.message.contains(detail)
        io.printed.isEmpty()

        where:
        answer | detail
        new RunChange.Unchanged(new TaskRun(CONTEXT, BURNED, null, null, false)) | 'changed nothing'
        new RunChange.Refused(RunRefusal.NO_OUTCOME) | 'NO_OUTCOME'
    }
}
