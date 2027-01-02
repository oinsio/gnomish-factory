package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.gated
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.report
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.revised
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.revising

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.status.StatusStanding.Approval
import com.github.oinsio.gnomish.status.StatusStanding.Gate
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The visit, the transition counts and a gate's pending signal in both renders of the status report
 * (design D21 of add-signal-transitions): the text lines and the JSON sections, with their omission
 * rules.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions (task 4.4).
 */
class StatusTransitionsSpec extends Specification {

    private static final String LAW_AT = 'Law at ' + LawReadings.COMMIT.hex()

    private static List<String> text(StatusReport report, ReportPlane plane = ReportPlane.CONSOLE) {
        new StatusTextRenderer(plane).renderFull(report).readLines()
    }

    private static Map json(StatusReport report) {
        new ObjectMapper().readValue(new StatusReportJsonMapper().serialize(report), Map)
    }

    /** The lines between the stage line and the decisions. */
    private static List<String> standing(List<String> lines) {
        lines.drop(2).takeWhile {
            !it.startsWith('Decisions')
        }
    }

    // Scenario: observability/status-report / A task after two transitions shows its counts
    def "FR16: a task after two transitions of one rule shows them against the limits, in a signalled visit"() {
        given:
        def report = report(revising(revised(2)), LawReadings.AT_COMMIT)

        expect: 'the text'
        standing(text(report)) == [
            'Visit: 5 (opened signalled by review/needs-revision, signal from the stage)',
            LAW_AT,
            'Transitions since the last human act:',
            '  review/needs-revision: 2 of 5',
            '  task: 2 of 15',
            '  lifetime: 2'
        ]

        and: 'the document'
        def document = json(report)
        document.currentStage.visit ==
                [number: 5, opening: 'signalled', rule: [stage: 'review', signal: 'needs-revision'], source: 'stage']
        document.law == [type: 'atCommit', commit: LawReadings.COMMIT.hex()]
        document.transitions == [
            rules: [
                [stage: 'review', signal: 'needs-revision', count: 2, limit: [type: 'known', value: 5]]
            ],
            task: [count: 2, limit: [type: 'known', value: 15]],
            lifetime: 2
        ]
    }

    // FR12, D13: the reason outlives the visit the signal opened, and the line does not call the
    //     signal what opened this one
    def "FR16: a visit opened #word shows the kept entry reason beside its own opening"() {
        given:
        def visit = StatusTransitionsFixture.signalled(5).next(opening)
        def state = new TaskState(new Position.AtStage('implement'), visit, 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0)
        def report = report(state, LawReadings.OF_RUN)

        expect:
        standing(text(report)) == [
            "Visit: 6 (opened ${word}; stage entered by review/needs-revision, signal from the stage)".toString()
        ]
        json(report).currentStage.visit ==
                [number: 6, opening: word, rule: [stage: 'review', signal: 'needs-revision'], source: 'stage']

        where:
        opening | word
        VisitOpening.RESUMED | 'resumed'
        VisitOpening.DECIDED | 'decided'
    }

    // Scenario: observability/status-report / A task with no transition shows no counts
    // Scenario: observability/status-report / The sections read from the law appear only with a value
    def "FR16: a task with no transition shows its visit alone, whatever the reading: #law.class.simpleName"() {
        given:
        def report = report(StartStates.at('implement'), law)

        expect:
        standing(text(report)) == ['Visit: 1 (opened started)']
        json(report).currentStage.visit == [number: 1, opening: 'started']
        !json(report).containsKey('law')
        !json(report).containsKey('transitions')
        !json(report).containsKey('pendingSignal')

        where:
        law << [
            LawReadings.OF_RUN,
            LawReadings.AT_COMMIT,
            LawReadings.NOT_READ
        ]
    }

    // Scenario: observability/status-report / A counted rule the law dropped is marked as gone
    def "FR16: a counted rule the law no longer holds keeps its count and is marked as gone"() {
        given:
        def report = report(revising(revised(1)), new StatusLawReading.AtCommit(LawReadings.RULES_DROPPED, LawReadings.COMMIT))

        expect:
        text(report).contains('  review/needs-revision: 1 (rule gone from the law)')
        json(report).transitions.rules == [
            [stage: 'review', signal: 'needs-revision', count: 1, limit: [type: 'ruleGone']]
        ]
    }

    def "D21: the report of a run prints no law line, and its document says the law is the run's own"() {
        given:
        def report = report(revising(revised(1)), LawReadings.OF_RUN)

        expect:
        text(report).contains('Transitions since the last human act:')
        !text(report).any {
            it.startsWith('Law')
        }
        json(report).law == [type: 'ofRun']
    }

    def "D21: a law not read leaves the counts, marks the limits unknown and gives its reason once, in one line"() {
        given: 'a reason of two lines, at a gate after two transitions'
        def reason = new StatusLawReading.NotRead(UntrustedText.subprocess('unknown revision\nfatal: origin/next'))
        def report = report(gated(revised(2)), reason)

        expect:
        standing(text(report)) == [
            'Visit: 9 (opened advanced)',
            'Law not read: unknown revision\\nfatal: origin/next',
            'Transitions since the last human act:',
            '  review/needs-revision: 2 (limit unknown)',
            '  task: 2 (limit unknown)',
            '  lifetime: 2',
            'Pending signal: changes-needed (from the stage); the stage an approval leads to is unknown'
        ]

        and:
        def document = json(report)
        document.law == [type: 'notRead', reason: 'unknown revision\\nfatal: origin/next']
        document.transitions.rules*.limit == [[type: 'unknown']]
        document.transitions.task == [count: 2, limit: [type: 'unknown']]
        document.pendingSignal == [signal: 'changes-needed', source: 'stage', approvalLeadsTo: [type: 'unknown']]
    }

    def "D21: a gate of a task with no transition says which law its approval was read against: #section.type"() {
        given:
        def report = report(gated(), law)

        expect:
        standing(text(report)) == ['Visit: 9 (opened advanced)'] + lines
        json(report).law == section
        !json(report).containsKey('transitions')

        where:
        law | section | lines
        LawReadings.OF_RUN | [type: 'ofRun'] | [
            'Pending signal: changes-needed (from the stage); an approval leads to implement'
        ]
        LawReadings.AT_COMMIT | [type: 'atCommit', commit: LawReadings.COMMIT.hex()] | [
            LAW_AT,
            'Pending signal: changes-needed (from the stage); an approval leads to implement'
        ]
        LawReadings.NOT_READ | [type: 'notRead', reason: 'the spec reads no law'] | [
            'Law not read: the spec reads no law',
            'Pending signal: changes-needed (from the stage); the stage an approval leads to is unknown'
        ]
    }

    def "D21: where an approval leads, in both renders: #approval"() {
        given:
        def pending = new PendingSignal(LawReadings.CHANGES_NEEDED, SignalSource.STAGE, [])
        def standing = new StatusStanding(LawReadings.OF_RUN, [], 0, new StatusStanding.Limit.Known(15), 0,
        Optional.of(new Gate(pending, approval)))

        expect:
        StandingLines.of(standing, ReportPlane.CONSOLE) == "Pending signal: changes-needed (from the stage); ${words}\n"
        json(showing(standing)).pendingSignal.approvalLeadsTo == target

        where:
        approval | words | target
        new Approval.Leads(new Position.AtStage('plan')) | 'an approval leads to plan' | [type: 'atStage', stage: 'plan']
        new Approval.Leads(new Position.PipelineEnd()) | 'an approval leads to the end of the pipeline' | [type: 'pipelineEnd']
        new Approval.Leads(new Position.AwaitingApproval('release')) | 'an approval leads to the gate of release' | [type: 'awaitingApproval', stage: 'release']
        new Approval.RuleGone() | 'its rule is gone from the law, so an approval leads to no stage' | [type: 'ruleGone']
    }

    def "D21: after a human act the lifetime total still shows the section"() {
        given:
        def state = finished(TransitionCounts.recorded([], 3))
        def report = report(state, LawReadings.OF_RUN)

        expect: 'no visit line at the end of the pipeline, where the document has no current stage'
        standing(text(report)) == [
            'Transitions since the last human act:',
            '  task: 0 of 15',
            '  lifetime: 3'
        ]
        json(report).currentStage == null
        json(report).transitions.rules == []
        json(report).law == [type: 'ofRun']
    }

    def "D21: the document places the law before the sections read from it"() {
        expect:
        json(report(gated(revised(1)), LawReadings.AT_COMMIT)).keySet().toList().subList(5, 8) ==
                [
                    'law',
                    'transitions',
                    'pendingSignal'
                ]
    }

    // The stage name comes back from the task branch, so it may neither open a line nor ping a team.
    //     The signal beside it has a grammar that holds no such character (SignalSpec)
    def "a rule's stage name leaves through the plane's one-line exit"() {
        given:
        def rule = new RuleRef('@team\nTotals: forged', new Signal('needs-revision'))
        def visit = new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(rule, SignalSource.STAGE)))
        def report = report(revising(TransitionCounts.recorded([visit], 1)), LawReadings.NOT_READ)

        expect:
        !text(report).any {
            it.startsWith('Totals: forged')
        }
        !text(report, ReportPlane.COMMENT).join('\n').contains('@team')
        text(report, ReportPlane.COMMENT).join('\n').contains('needs-revision')
    }

    def "the stage line shows a stage name through the plane's one-line exit too: #position"() {
        given:
        def state = StartStates.inFirstVisit(position, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def report = report(state, LawReadings.NOT_READ)

        expect:
        text(report)[1] == "Stage: ${words}"
        !text(report, ReportPlane.COMMENT)[1].contains('@team')

        where:
        position | words
        new Position.AtStage('@team\nTotals: forged') | '@team\\nTotals: forged'
        new Position.AwaitingApproval('@team\nTotals: forged') | "awaiting approval after '@team\\nTotals: forged'"
    }

    /** The report of a gate showing {@code standing} in place of the one its law gives. */
    private static StatusReport showing(StatusStanding standing) {
        def base = report(gated(), LawReadings.OF_RUN)
        new StatusReport(base.taskId(), base.title(), base.body(), base.position(), base.visit(), standing,
                base.attemptsUsed(), base.attempts(), base.decisions(), base.lastDecision(), base.totals(), null, null, [])
    }

    private static TaskState finished(TransitionCounts counts) {
        new TaskState(new Position.PipelineEnd(), new StageVisit(4, VisitOpening.APPROVED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, counts, Optional.empty(), Optional.empty())
    }
}
