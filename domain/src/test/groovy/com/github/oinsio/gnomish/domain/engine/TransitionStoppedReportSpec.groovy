package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import spock.lang.Specification

/**
 * The transition-stopped report (design D11 of add-signal-transitions): the record {@link
 * EscalationReport.TransitionStopped} and its one factory from a refusal, {@link
 * TransitionStoppedReport#of}. {@code RefusedTransitionSpec} drives it where a refused transition stops a run.
 *
 * <p>Implements FR7 of add-signal-transitions (task 3.3).
 */
class TransitionStoppedReportSpec extends Specification {

    static final RuleRef REVIEW_REVISION = new RuleRef('review', new Signal('needs-revision'))
    static final RuleRef REVIEW_REPLAN = new RuleRef('review', new Signal('replan'))

    static StageVisit opened(int number, RuleRef rule, SignalSource source) {
        SignalledVisits.opened(number, rule, source)
    }

    static TaskState at(TransitionCounts counts) {
        new TaskState(new Position.AtStage('review'), new StageVisit(8, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVIEW_REVISION, SignalSource.STAGE))),
                0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, counts)
    }

    static final List<StageVisit> THREE = [
        opened(3, REVIEW_REVISION, SignalSource.STAGE),
        opened(5, REVIEW_REPLAN, SignalSource.ARBITER),
        opened(8, REVIEW_REVISION, SignalSource.STAGE)
    ]

    // Scenario: pipeline/stage-transitions / The report lists the transitions
    def "a refusal of the #limit limit after three transitions reports the rule, #reason, the limit and the three transitions"() {
        given:
        def state = at(TransitionCounts.recorded(THREE, 9))

        when:
        def report = TransitionStoppedReport.of(new PositionChoice.Refused(REVIEW_REVISION, limit, value), state)

        then:
        report == new EscalationReport.TransitionStopped(REVIEW_REVISION, reason, value, THREE)
        report.rule() == REVIEW_REVISION
        report.reason() == reason
        report.limit() == value
        report.transitions()*.number() == [3, 5, 8]
        report.transitions()*.reason()*.get()*.rule() == [
            REVIEW_REVISION,
            REVIEW_REPLAN,
            REVIEW_REVISION
        ]
        report.transitions()*.reason()*.get()*.source() == [
            SignalSource.STAGE,
            SignalSource.ARBITER,
            SignalSource.STAGE
        ]

        where:
        limit | value || reason
        PositionChoice.Limit.RULE | 2 || EscalationReport.TransitionStopped.Reason.RULE_LIMIT
        PositionChoice.Limit.TASK | 3 || EscalationReport.TransitionStopped.Reason.TASK_LIMIT
    }

    def "FR14: a refusal for no progress reports the findings that repeat beside its three firings"() {
        given:
        def refused = new PositionChoice.Refused(REVIEW_REVISION, PositionChoice.Limit.NO_PROGRESS, 3, [SignalFindings.BLOCKING])

        expect:
        TransitionStoppedReport.of(refused, at(TransitionCounts.recorded(THREE, 9))) ==
                new EscalationReport.TransitionStopped(REVIEW_REVISION, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, THREE, [SignalFindings.BLOCKING])
    }

    def "FR14: a report of #reason with #findings.size() findings is refused, since only no progress names them"() {
        when:
        new EscalationReport.TransitionStopped(REVIEW_REVISION, reason, 3, [], findings)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "EscalationReport.TransitionStopped.findings must be ${rule}, got the reason ${reason.wire()}"

        where:
        reason | findings || rule
        EscalationReport.TransitionStopped.Reason.NO_PROGRESS | [] || 'present'
        EscalationReport.TransitionStopped.Reason.RULE_LIMIT | SignalFindings.TWO || 'empty'
        EscalationReport.TransitionStopped.Reason.TASK_LIMIT | SignalFindings.TWO || 'empty'
    }

    def "FR14: the findings of a refusal and of its report are copied and unmodifiable"() {
        given:
        def source = [SignalFindings.BLOCKING]
        def refused = new PositionChoice.Refused(REVIEW_REVISION, PositionChoice.Limit.NO_PROGRESS, 3, source)
        def report = new EscalationReport.TransitionStopped(REVIEW_REVISION, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [], source)

        when:
        source.clear()

        then:
        refused.findings() == [SignalFindings.BLOCKING]
        report.findings() == [SignalFindings.BLOCKING]

        when:
        report.findings().clear()

        then:
        thrown(UnsupportedOperationException)
    }

    def "a refusal with no transition since the last human act lists none"() {
        expect:
        TransitionStoppedReport.of(new PositionChoice.Refused(REVIEW_REVISION, PositionChoice.Limit.TASK, 0), at(TransitionCounts.none())) ==
                new EscalationReport.TransitionStopped(REVIEW_REVISION, EscalationReport.TransitionStopped.Reason.TASK_LIMIT, 0, [])
    }

    def "the report's transitions are copied and unmodifiable"() {
        given:
        def source = new ArrayList<StageVisit>(THREE)
        def report = new EscalationReport.TransitionStopped(REVIEW_REVISION, EscalationReport.TransitionStopped.Reason.TASK_LIMIT, 3, source)

        when:
        source.clear()

        then:
        report.transitions() == THREE

        when:
        report.transitions().add(opened(9, REVIEW_REPLAN, SignalSource.ARBITER))

        then:
        thrown(UnsupportedOperationException)
    }

    def "a negative limit is refused, naming the component"() {
        when:
        new EscalationReport.TransitionStopped(REVIEW_REVISION, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, -1, [])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'EscalationReport.TransitionStopped.limit must not be negative, got -1'
    }

    def "a limit of zero is kept as given"() {
        expect:
        new EscalationReport.TransitionStopped(REVIEW_REVISION, EscalationReport.TransitionStopped.Reason.TASK_LIMIT, 0, []).limit() == 0
    }
}
