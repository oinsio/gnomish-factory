package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.state.TaskOutcomeDto
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code gnomish run --resume} of a checkpoint whose pending signal lost its rule (FR15 of
 * add-signal-transitions), on both lifecycle media over a bare origin: no approval is
 * written, the run parks as a mismatch naming the stage and the signal (design D25), and the approval
 * goes through once the rule is back in the law. {@code RunResumeMismatchParkSpec} holds the other
 * causes of a mismatch.
 */
class RunResumeGoneRuleSpec extends Specification {

    private static final String TASK = 'GONE-1'
    private static final Signal SIGNAL = new Signal('needs-revision')

    @TempDir
    Path tempDir

    def "FR15: on #medium, the resume of a gate whose pending signal lost its rule parks as a mismatch once, and the rule's return lets the approval through"() {
        given: 'a manual pass with a signal, parked at its gate, on origin'
        ContinuationMedium m = medium == 'host'
                ? new HostContinuationMedium(tempDir.resolve('host'))
                : new ContainerContinuationMedium(tempDir.resolve('container'))
        m.park(TASK, ruled(), 'signal-declared-then-signalless')
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.commits()
        assert history.state(parked.last()).position() == new Position.AwaitingApproval('build')
        assert history.state(parked.last()).pendingSignal() == Optional.of(new PendingSignal(SIGNAL, SignalSource.STAGE, []))
        assert history.outcome(parked.last()) instanceof TaskOutcomeDto.Paused

        when: 'the operator resumes it under a law without the rule'
        def first = m.resume(TASK, ParkPipelines.lastGate(), 'plain-round', null)
        def mismatch = history.commits()

        then: 'the mismatch is parked, naming the stage and the signal, and no approval is written'
        mismatchOf(first)
        mismatch.size() == parked.size() + 1
        history.subject(mismatch.last()) == 'gnomish: task escalated'
        history.outcome(mismatch.last()) instanceof TaskOutcomeDto.Escalated
        history.state(mismatch.last()) == history.state(parked.last())

        when: 'the same resume again, over the gate whose tip records the mismatch already'
        def second = m.resume(TASK, ParkPipelines.lastGate(), 'plain-round', null)

        then: 'it ends the same way, and the park that stands needs no second commit'
        mismatchOf(second)
        history.commits() == mismatch

        when: 'the rule is back in the law'
        m.resume(TASK, ruled(), 'signal-declared-then-signalless', null)
        def approval = history.after(mismatch.last()).first()

        then: 'the approval follows the signal'
        history.subject(approval) == 'gnomish: task approved'
        history.position(approval) == new Position.AtStage('build')
        history.state(approval).visit().opening() == VisitOpening.SIGNALLED
        history.state(approval).pendingSignal().isEmpty()

        where:
        medium << ['host', 'container']
    }

    private static boolean mismatchOf(ResumeEnd end) {
        assert new RunExitCodeMapper().getExitCode(end.stop) == 10
        def report = ((end.stop as RunParkedException).outcome() as TaskOutcome.Escalated).report()
        assert report == new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('build', SIGNAL)))
        assert end.printed.contains('stage build') && end.printed.contains('signal needs-revision')
        true
    }

    /** The one gated stage of {@link ParkPipelines#lastGate}, whose signal leads back to itself. */
    private static PipelineDefinition ruled() {
        def build = ParkPipelines.lastGate().findStage('build')
        new PipelineDefinition('1', build.limits(), [
            new StageDefinition(build.name(), build.purpose(), [], [], build.executor(), build.instructionsRef(), [], build.limits(),
            AdvancementMode.MANUAL, false, null, [
                new TransitionRule(SIGNAL, 'build', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ])
    }
}
