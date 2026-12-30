package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RecordedRuleCheck
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.status.LoggingEventListener
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * {@code CheckpointApproval.approve} (FR3 of make-checkpoint-gate-durable; design D17 of
 * model-task-run-aggregate): the approval is the {@code Approve} command applied through the
 * lifecycle port, naming the gate read off the tip and the pinned definition, and the state the
 * continuation runs from is the state of the run the write applied. The caller computes no state.
 */
class CheckpointApprovalApproveSpec extends Specification {

    private static final Signal SIGNAL = new Signal('needs-revision')
    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('build')

    private static final TaskRun RUN = new TaskRun(CheckpointMechanicsFixtures.context(),
    CheckpointMechanicsFixtures.gatedAt('build'), new RecordedOutcome.Paused('build'), null, true)

    // FR3: one Approve, the tip's gate and the pinned definition; the continuation runs from the applied run
    def "the approval applies Approve once and continues from the state of the applied run"() {
        given:
        def repository = new RunRepositoryDouble(RUN)

        when:
        def approved = applied(CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(CheckpointMechanicsFixtures.gatedAt('build')), CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty()))

        then:
        repository.commands == [
            new RunCommand.Approve(GATE, CheckpointMechanicsFixtures.gatedPipeline())
        ]
        repository.commits == 1
        approved == repository.run
        approved.state().position() == new Position.AtStage('test')
        repository.run.outcome() == null
    }

    // FR15 of add-signal-transitions: what the gate rests on left the law, so nothing is recorded, and
    //     the engine, handed the gate as it stands, parks the task as a mismatch (GoneRulePreflightSpec)
    // Scenario: pipeline/stage-transitions / A rule that no longer allows the source counts as gone
    def "a gate the law cannot open is answered as the mismatch, and nothing is recorded, with #reply when #why"() {
        given:
        def repository = new RunRepositoryDouble(CheckpointMechanicsFixtures.runAt(gated))
        RunChange answer = null
        PauseContinuation pause = null

        when:
        def lines = operatorLines {
            answer = CheckpointApproval.approve(repository, repository.run, law, reply)
            pause = CheckpointApproval.continuePause(repository, repository.run, law, reply)
        }

        then:
        answer == new RunChange.Mismatched(RecordedRuleCheck.missing(law, gated).get())
        pause.run().is(repository.run)
        repository.run.state() == gated
        repository.commits == 0
        lines.isEmpty()

        where:
        [reply, why, gated, law] << [
            [
                Optional.empty(),
                Optional.of(GateReply.fromTracker('Looks good.', Instant.EPOCH))
            ],
            [
                [
                    'the pending signal has no rule',
                    CheckpointMechanicsFixtures.gatedWithSignal('build'),
                    CheckpointMechanicsFixtures.gatedPipeline()
                ],
                [
                    'its rule now allows only a human',
                    CheckpointMechanicsFixtures.gatedWithSignal('build'),
                    CheckpointMechanicsFixtures.gatedPipeline(new TransitionRule(SIGNAL, 'test', [SignalSource.HUMAN] as Set, OptionalInt.empty(), Optional.empty()))
                ],
                [
                    'its stage left the pipeline',
                    CheckpointMechanicsFixtures.gatedAt('retired'),
                    CheckpointMechanicsFixtures.gatedPipeline()
                ]
            ]
        ].combinations().collect { given, row -> [given, *row] }
    }

    // D21 of add-signal-transitions: no record holds a target, so the law of the approval names it
    // Scenario: pipeline/stage-transitions / A rule with another target is followed
    def "the approval of a pending signal moves to the target the rule names today: #target"() {
        given:
        def gated = CheckpointMechanicsFixtures.gatedWithSignal('build')
        def repository = new RunRepositoryDouble(new TaskRun(CheckpointMechanicsFixtures.context(), gated, new RecordedOutcome.Paused('build'), null, true))
        def law = CheckpointMechanicsFixtures.gatedPipeline(new TransitionRule(SIGNAL, target, [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty()))

        when:
        def approved = applied(CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(gated), law, Optional.empty()))

        then:
        repository.commits == 1
        approved.state().position() == new Position.AtStage(target)
        approved.state().visit().opening() == VisitOpening.SIGNALLED

        where:
        target << ['build', 'test']
    }

    // NFR-O1 of add-signal-transitions: the approval lets the stage's signal take effect, so the line names the stage
    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "an approval that follows the pending signal is one transition line, written after the commit, by #operation"() {
        given:
        def gated = CheckpointMechanicsFixtures.gatedWithSignal('build')
        def repository = new RunRepositoryDouble(new TaskRun(CheckpointMechanicsFixtures.context(), gated, new RecordedOutcome.Paused('build'), null, true))
        def law = CheckpointMechanicsFixtures.gatedPipeline(new TransitionRule(SIGNAL, 'build', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty()))
        TaskRun approved = null

        when:
        def lines = operatorLines {
            approved = operation == 'approve'
            ? applied(CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(gated), law, Optional.empty()))
            : CheckpointApproval.continuePause(repository, CheckpointMechanicsFixtures.runAt(gated), law, Optional.empty()).run()
        }

        then:
        approved.state().visit().reason() == Optional.of(new EntryReason(new RuleRef('build', SIGNAL), SignalSource.STAGE))
        lines == [
            'transition taken: task=PROJ-1, stage=build, signal=needs-revision, source=stage, target=build, visit=2'
        ]

        where:
        operation << ['approve', 'continuePause']
    }

    def "an approval that takes the stage's exit, and one of a gate whose rule is gone, write no transition line"() {
        given:
        def repository = new RunRepositoryDouble(CheckpointMechanicsFixtures.runAt(gated))

        expect:
        operatorLines {
            CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(gated), CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty())
        }.isEmpty()
        repository.commits == commits

        where:
        gated | commits
        CheckpointMechanicsFixtures.gatedAt('build') | 1
        CheckpointMechanicsFixtures.gatedWithSignal('build') | 0
    }

    // D25 of add-signal-transitions: a stage that passed rests on the pending signal alone
    // Scenario: pipeline/stage-transitions / A passed gate does not rest on the signal that opened its visit
    def "a gate with no pending signal is approved to the stage's exit though the rule that opened its visit is gone"() {
        given:
        def passed = CheckpointMechanicsFixtures.gatedAt('build')
        def visit = new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(new RuleRef('test', SIGNAL), SignalSource.STAGE)))
        def gated = new TaskState(passed.position(), visit, 0, [], passed.totals(), passed.executorVersions(), [], 0,
        TransitionCounts.recorded([visit], 1), Optional.empty(), Optional.empty())
        def repository = new RunRepositoryDouble(new TaskRun(CheckpointMechanicsFixtures.context(), gated, new RecordedOutcome.Paused('build'), null, true))

        when:
        def approved = applied(CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(gated), CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty()))

        then:
        repository.commands.size() == 1
        repository.commits == 1
        approved.state().position() == new Position.AtStage('test')
        approved.state().visit().opening() == VisitOpening.APPROVED
    }

    // FR3: a state that is not at a gate has nothing to approve; nothing is applied
    def "a state that is not at a gate applies nothing"() {
        given:
        def repository = Mock(TaskRepository)

        when:
        CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(StartStates.at('test')), CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty())

        then:
        def fault = thrown(IllegalStateException)
        fault.message.contains('PROJ-1')
        0 * repository._
    }

    // FR3, NFR-R2: a refusal decided on the tip arrives as the write's exception, unchanged
    def "a refused approval propagates the write's exception"() {
        given:
        def refusal = new CheckpointApprovalRefusedException('PROJ-1', GATE, new Position.AtStage('test'))
        def repository = Stub(TaskRepository) {
            apply(*_) >> {
                throw refusal
            }
        }
        def law = CheckpointMechanicsFixtures.gatedPipeline(new TransitionRule(SIGNAL, 'test', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty()))
        Exception raised = null

        when:
        def lines = operatorLines {
            try {
                CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(gated), law, Optional.empty())
            } catch (CheckpointApprovalRefusedException e) {
                raised = e
            }
        }

        then:
        raised.is(refusal)

        and: 'nothing landed, so no transition is announced'
        lines.isEmpty()

        where:
        gated << [
            CheckpointMechanicsFixtures.gatedAt('build'),
            CheckpointMechanicsFixtures.gatedWithSignal('build')
        ]
    }

    // Design D17: an approval lands an applied run or throws the write's refusal
    def "an answer an approval cannot have (#detail) is an internal fault"() {
        given:
        def repository = Stub(TaskRepository) {
            apply('PROJ-1', new RunCommand.Approve(GATE, CheckpointMechanicsFixtures.gatedPipeline())) >> answer
        }

        when:
        CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(CheckpointMechanicsFixtures.gatedAt('build')), CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty())

        then:
        def fault = thrown(IllegalStateException)
        fault.message == "the approval of the gate of PROJ-1 ${detail}".toString()

        where:
        answer | detail
        new RunChange.Unchanged(RUN) | 'changed nothing'
        new RunChange.StillAsked(new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([]))) | 'is still asked'
        new RunChange.Refused(RunRefusal.NOT_AT_GATE) | 'was refused NOT_AT_GATE'
    }

    /** What the operator log says of the engine's events while {@code step} runs. */
    private static List<String> operatorLines(Closure step) {
        LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            step.call()
        }*.formattedMessage
    }

    /** The run of an applied answer. */
    private static TaskRun applied(RunChange answer) {
        (answer as RunChange.Applied).run()
    }
}
