package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.MismatchResumes
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A park for no progress as a human meets it (FR14 of add-signal-transitions), by the real {@code run}
 * and {@code take} over a bare origin: a fake-agent review gives its signal with the same blocking
 * finding every round, the third firing parks the task under a rule limit of five, and the report on the
 * branch, on the console and in the tracker names the finding.
 */
class NoProgressParkSpec extends Specification implements GateReturns, MismatchResumes {

    private static final String SCENARIO = 'signal-with-finding-every-round'
    private static final RuleRef RULE = new RuleRef('review', new Signal('needs-revision'))

    /** The report as both planes print it, nothing in it being hostile, over the visits the rule opened. */
    private static String printed(int first, int second) {
        """\
        Transition stopped: no progress, the rule fired 3 times in a row with the same blocking finding.
        Rule: stage review, signal needs-revision
        Repeated findings:
          - load may answer null (src/Foo.java)
        Transitions since the last human act:
          - visit ${first}: stage review, signal needs-revision, by stage
          - visit ${second}: stage review, signal needs-revision, by stage
        """.stripIndent()
    }

    @TempDir
    Path tempDir

    /** One review whose rule leads back to it under the default limit. */
    private static PipelineDefinition law() {
        def review = ParkPipelines.asking('review').findStage('review')
        new PipelineDefinition('1', review.limits(), [
            GateSignals.stage(review, AdvancementMode.AUTO, [
                new TransitionRule(RULE.signal(), 'review', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ], null)
        ], null, [], [], [], TransitionLimits.DEFAULTS)
    }

    private static boolean parkedForNoProgress(BranchHistory history, List<Integer> visits) {
        def report = history.record(history.tip()).lastEscalation() as EscalationReport.TransitionStopped
        assert history.outcome(history.tip()) != null
        assert report.rule() == RULE
        assert report.reason() == EscalationReport.TransitionStopped.Reason.NO_PROGRESS
        assert report.limit() == 3
        assert report.transitions()*.number() == visits
        assert report.findings() == [
            new VerdictAnswer.Result(ResultLevel.ERROR, new Finding('load may answer null', 'src/Foo.java', null),
            FindingFingerprint.of(Optional.of('missing-null-check'), Optional.of('src/Foo.java'), Optional.of('Foo.load')))
        ]
        assert history.state(history.tip()).transitions().task() == 2
        true
    }

    // Scenario: pipeline/stage-transitions / The third firing with the same blocking finding parks
    def "FR14: on #medium, a run parks on the review's third firing"() {
        given:
        def m = mediumOf(medium)

        when:
        m.park('NO-PROGRESS-1', law(), SCENARIO)

        then:
        parkedForNoProgress(new BranchHistory(m.origin(), 'NO-PROGRESS-1'), [2, 3])

        where:
        medium << ['host', 'container']
    }

    // The host alone: the container's resume in this harness ends inside its first round (MismatchResumes.stageRun).
    def "FR14: a reply starts the series anew, and the run that finds the same three times more parks and prints it"() {
        given:
        def m = mediumOf('host')
        m.park('NO-PROGRESS-2', law(), SCENARIO)
        def history = new BranchHistory(m.origin(), 'NO-PROGRESS-2')

        when: 'the reply opens visit 4'
        def end = m.resume('NO-PROGRESS-2', law(), SCENARIO, 'Go on: the next revision settles it.')

        then:
        parkedForNoProgress(history, [5, 6])
        reportOf(end) == parkedReport(history)
        end.printed.contains(printed(5, 6))
    }

    // Scenario: pipeline/stage-transitions / The third firing with the same blocking finding parks
    def "FR14: a take parks on the review's third firing, and the tracker comment names the finding"() {
        given:
        Path argv = tempDir.resolve("${SCENARIO}.log")
        world = takeHostWorld(tempDir.resolve('w'), law(), [], FakeAgentSupport.propertiesCapturingArgv(SCENARIO, argv), argv, [:])
        history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)

        when:
        world.pickup()

        then:
        parkedForNoProgress(history, [2, 3])
        parkReason() == ParkReason.ESCALATION
        world.agentRounds.call() == 3
        parkReports().size() == 1
        parkReports()[0].contains(printed(2, 3))
    }
}
