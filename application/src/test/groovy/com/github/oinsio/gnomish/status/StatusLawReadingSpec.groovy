package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.CONTEXT
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.REVISE
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.gated
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.report
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.revised
import static com.github.oinsio.gnomish.status.StatusTransitionsFixture.revising

import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.status.StatusStanding.Approval
import com.github.oinsio.gnomish.status.StatusStanding.Gate
import com.github.oinsio.gnomish.status.StatusStanding.Limit
import com.github.oinsio.gnomish.status.StatusStanding.RuleCount
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The three forms of {@link StatusLawReading} and what {@link StatusReport#build} makes of each
 * (design D16, D21 of add-signal-transitions): a law, whoever read it, gives each count its limit
 * and a gate's approval its stage, and a law that was not read leaves both unknown and every
 * recorded fact in place.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions (task 4.4).
 */
class StatusLawReadingSpec extends Specification {

    static final PendingSignal PENDING = new PendingSignal(LawReadings.CHANGES_NEEDED, SignalSource.STAGE, [])

    def "the reading has exactly the three forms: of the run, at a commit, not read"() {
        expect:
        StatusLawReading.permittedSubclasses as Set == [
            StatusLawReading.OfRun,
            StatusLawReading.AtCommit,
            StatusLawReading.NotRead
        ] as Set
    }

    def "a law #form gives each count its limit and the approval its stage"() {
        expect:
        report(gated(revised(2, 3)), law).standing() == new StatusStanding(law, [
            new RuleCount(REVISE, 2, new Limit.Known(5))
        ], 2, new Limit.Known(15), 3, Optional.of(new Gate(PENDING, new Approval.Leads(new Position.AtStage('implement')))))

        where:
        form | law
        'of the run' | LawReadings.OF_RUN
        'read at a commit' | LawReadings.AT_COMMIT
    }

    def "a law not read leaves each limit and the approval's stage unknown"() {
        expect:
        report(gated(revised(2, 3)), LawReadings.NOT_READ).standing() == new StatusStanding(LawReadings.NOT_READ, [
            new RuleCount(REVISE, 2, new Limit.Unknown())
        ], 2, new Limit.Unknown(), 3, Optional.of(new Gate(PENDING, new Approval.Unknown())))
    }

    def "a law that dropped the rules marks the counted rule and the approval as gone, and keeps the task limit"() {
        given:
        def law = new StatusLawReading.OfRun(LawReadings.RULES_DROPPED)

        expect:
        report(gated(revised(1)), law).standing() == new StatusStanding(law, [
            new RuleCount(REVISE, 1, new Limit.RuleGone())
        ], 1, new Limit.Known(15), 1, Optional.of(new Gate(PENDING, new Approval.RuleGone())))
    }

    // Scenario: observability/status-report / The same record and the same law give the same report
    def "FR16: a report built twice from one state and one reading is equal: #law.class.simpleName"() {
        given:
        def state = revising(revised(2))

        expect:
        report(state, law) == report(state, law)

        where:
        law << [
            LawReadings.OF_RUN,
            LawReadings.AT_COMMIT,
            LawReadings.NOT_READ
        ]
    }

    // Scenario: observability/status-report / A report with no reading of the law keeps every recorded fact
    def "FR16: a report whose law was not read keeps every recorded fact"() {
        given:
        def state = StatusReportReferenceFixture.referenceTaskState()

        when:
        def read = StatusReport.build(CONTEXT, state, LawReadings.AT_COMMIT, null, null, [])
        def notRead = StatusReport.build(CONTEXT, state, LawReadings.NOT_READ, null, null, [])

        then: 'the limits differ'
        read.standing().rules()*.limit() != notRead.standing().rules()*.limit()

        and: 'and nothing the record holds does'
        notRead.position() == read.position()
        notRead.attempts() == read.attempts()
        notRead.attempts().size() == 2
        notRead.decisions() == read.decisions()
        notRead.visit() == read.visit()
        notRead.visit() == state.visit()
        counts(notRead) == counts(read)
        counts(notRead) == [[(REVISE): 2], 2, 3]
    }

    def "the counted rules are a copy the caller cannot change"() {
        given:
        def rules = [
            new RuleCount(REVISE, 1, new Limit.Unknown())
        ]
        def standing = new StatusStanding(LawReadings.NOT_READ, rules, 1, new Limit.Unknown(), 1, Optional.empty())

        when:
        rules.clear()

        then:
        standing.rules().size() == 1
    }

    // D21: a tracker report's head states the same visit and standing, and never the state's rounds
    def "the head of a tracker report carries the visit and the standing and no round"() {
        given:
        def state = StatusReportReferenceFixture.referenceTaskState()

        when:
        def head = StatusReport.withoutRounds(CONTEXT, state, LawReadings.OF_RUN)

        then:
        head.visit() == state.visit()
        head.standing() == StatusReport.build(CONTEXT, state, LawReadings.OF_RUN, null, null, []).standing()
        head.position() == state.position()
        head.totals() == state.totals()
        head.attempts().isEmpty()
        head.attemptsUsed() == 0
    }

    private static List counts(StatusReport report) {
        def standing = report.standing()
        [
            standing.rules().collectEntries {
                [(it.rule()): it.count()]
            },
            standing.taskCount(),
            standing.lifetime()
        ]
    }
}
