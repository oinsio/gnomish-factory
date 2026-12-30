package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The return of a gate through the tracker (rows 21 to 23 of add-signal-transitions' state table): in
 * which order the approval, the acknowledge and the run happen, and what a reply leaves that is refused
 * or meets a mismatch. Which reply is read is {@link TakeLoadedBranchRoutesSpec}. The same steps over git on both media are {@code TakeGateReplySpec}
 * and {@code TakeGateReplyKillSpec}.
 */
class TakeCheckpointReturnSpec extends Specification implements RunChainFakes {

    ResumeMechanics<ResumeBootstrap> mechanics = Mock(ResumeMechanics)
    Tracker tracker = Mock(Tracker)

    def gated = CheckpointMechanicsFixtures.gatedAt('build')
    def branch = LoadedBranchFixtures.host(LoadedBranchFixtures.documents(null, null, gated, false))
    TaskRun approved = CheckpointMechanicsFixtures.runAt(StartStates.at('test'))
    def continued = new TakeResult.AwaitingHuman(approved.state(), ParkReason.CHECKPOINT, 'next gate')
    List<String> calls = []

    def "a return with no reply approves the gate bare, looks for no reply and acknowledges nothing"() {
        when:
        def result = returning().resumeWithoutReply(order(), branch)

        then:
        1 * mechanics.approveCheckpoint(_, branch, Optional.empty()) >> {
            calls << 'approve'; new RunChange.Applied(approved)
        }
        1 * mechanics.resumeWithoutDecision(_, branch, approved.state()) >> {
            calls << 'run'; continued
        }
        0 * _
        calls == ['approve', 'run']
        result.is(continued)
    }

    // The route asks the law first, so a bare approval that meets a mismatch is a broken caller
    def "a bare approval answered as a mismatch is an internal fault"() {
        when:
        returning().resumeWithoutReply(order(), branch)

        then:
        1 * mechanics.approveCheckpoint(_, branch, Optional.empty()) >> new RunChange.Mismatched(RULE_GONE)
        0 * _
        def fault = thrown(IllegalStateException)
        fault.message == 'the return of the checkpoint of PROJ-1 met a pipeline mismatch'
    }

    // Scenario: tracker/tracker-take / Ack precedes acting
    // Scenario: tracker/tracker-take / Reply consumed on resume
    def "the reply is recorded with the approval, acknowledged, and only then acted on"() {
        when:
        def result = returning().resumeWithReply(order(), branch, gated, 'build', 'Looks good.')

        then:
        1 * mechanics.approveCheckpoint(_, branch, Optional.of('Looks good.')) >> {
            calls << 'approve'; new RunChange.Applied(approved)
        }
        1 * tracker.acknowledgeDecision(_, 'Looks good.') >> {
            calls << 'acknowledge'
        }
        1 * mechanics.resumeDecided(_, branch, approved.context(), approved.state()) >> {
            calls << 'run'; continued
        }
        0 * _
        calls == [
            'approve',
            'acknowledge',
            'run'
        ]
        result.is(continued)
    }

    // Scenario: pipeline/stage-transitions / A reply with no signal does not open a gate whose pending rule is gone
    def "a reply that meets a gate the law cannot open is not acknowledged, and the engine parks the gate as recorded"() {
        when:
        def result = returning().resumeWithReply(order(), branch, gated, 'build', 'Looks good.')

        then:
        1 * mechanics.approveCheckpoint(_, branch, Optional.of('Looks good.')) >> new RunChange.Mismatched(RULE_GONE)
        1 * mechanics.resumeWithoutDecision(_, branch, gated) >> continued
        0 * _
        result.is(continued)
    }

    // Scenario: tracker/tracker-take / A returned checkpoint with a mistyped signal is parked again
    def "a refused reply parks the task again as #reason: nothing acknowledged, nothing run, the line and #offer in the comment"() {
        when:
        def result = returning().resumeWithReply(order(law), branch, gated, 'build', 'Signal: go-back')

        then:
        1 * mechanics.approveCheckpoint(_, branch, Optional.of('Signal: go-back')) >> {
            throw new GateReplyRefusedException('PROJ-1', UntrustedText.tracker('Signal: go-back @team'), Optional.ofNullable(mismatch), new RuntimeException('refused'))
        }
        1 * tracker.park(_, reason, _) >> { ref, parkedAs, String report ->
            calls << report
        }
        0 * _

        and:
        calls == [
            'The last reply opens with this line, which gives no signal a human may give at this checkpoint:\n'
            + UntrustedText.tracker('Signal: go-back @team').forComment()
            + "\n\nThe checkpoint after stage 'build' was not approved, and nothing was recorded.\n" + offered
            + '\n\nPost a new reply, then move the task back to ready. ' + wayOn
            + ' A return without a new reply reads the same line again.'
        ]
        !calls.first().contains('@team')
        result == new TakeResult.AwaitingHuman(gated, reason, calls.first())

        where:
        offer | reason | mismatch | law | offered | wayOn
        'the signals' | ParkReason.CHECKPOINT | null | REDO |
                'A reply may name one of these signals on its first line:\nSignal: redo' | APPROVES
        'that there is none' | ParkReason.CHECKPOINT | null | CheckpointMechanicsFixtures.gatedPipeline() |
                'No rule of this stage takes a signal from a human.' | APPROVES
        'the mismatch with the signals' | ParkReason.INFRA | RULE_GONE | REDO |
                TerminalOutcomeRender.renderEscalation(RULE_GONE, ReportPlane.COMMENT) + '\nA reply may name one of these signals on its first line:\nSignal: redo' |
                'Until the pipeline is fixed, only a reply that gives a signal a human may give opens the checkpoint.'
    }

    private static final String APPROVES =
    "A reply that does not begin with the word 'signal' approves the checkpoint and is recorded as a decision."

    private static final EscalationReport.PipelineMismatch RULE_GONE =
    new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('build', new Signal('needs-revision'))))

    private static final PipelineDefinition REDO =
    CheckpointMechanicsFixtures.gatedPipeline(new TransitionRule(new Signal('redo'), 'build', [SignalSource.HUMAN] as Set, OptionalInt.empty(), Optional.empty()))

    private TakeCheckpointReturn<ResumeBootstrap> returning() {
        new TakeCheckpointReturn<ResumeBootstrap>(mechanics)
    }

    private TakeOrder order(PipelineDefinition law = CheckpointMechanicsFixtures.gatedPipeline()) {
        takeOrder(heldByUs(), tracker, runOrder(law))
    }
}
