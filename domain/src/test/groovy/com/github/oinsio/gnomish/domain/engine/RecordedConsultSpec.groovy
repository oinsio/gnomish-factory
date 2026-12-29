package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The consult's outcome as the asking round records it (design D12 of add-decision-arbiter, as
 * amended 2026-12-07): author, scope (D8 as amended), instant and kind with its texts, mapped once from the live outcome with
 * the usage left to the round's {@code decision} participant entry; the asking round's stop carries
 * it, and the escalation a recorded stop raises names it.
 *
 * <p>FR5, FR6, FR9, NFR-R1 of add-decision-arbiter.
 */
class RecordedConsultSpec extends Specification {

    static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')
    static final Denial FIRST = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))
    static final Denial SECOND = new Denial(new Finding('egress denied: npmjs.org', 'npmjs.org', null), new DenialIdentity('start-2', '1'))
    static final ExecutorUsage USAGE =new ExecutorUsage(null, [], ['opus': new ModelUsage(new TokenUsage(1, 2, 0, 0), null)])
    static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(UntrustedText.agent('Keep it?'),
    ConsultOptions.ofGnome([
        UntrustedText.agent('keep it'),
        UntrustedText.agent('remove it')
    ]))

    // FR5, D12: every live outcome kind maps onto its recorded kind with its texts, the usage dropped
    def "the #live.class.simpleName outcome is recorded as #recorded.class.simpleName with its texts"() {
        expect:
        RecordedConsult.of('claude', DecisionScope.TASK, AT, live) == new RecordedConsult('claude', DecisionScope.TASK, AT, recorded, [])

        where:
        live || recorded
        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), USAGE, []) ||
        new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'))
        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), null, USAGE, []) ||
        new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), null)
        new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), USAGE, []) ||
        new RecordedConsult.CannotDecide(UntrustedText.agent('no rule'))
        new ConsultOutcome.CannotConsult(UntrustedText.factory('down'), USAGE, []) ||
        new RecordedConsult.CannotConsult(UntrustedText.factory('down'))
    }

    // FR20 of fix-egress-denial-channel, D20: the record keeps the consult's denials, unlike the usage
    def "the #live.class.simpleName outcome's denials ride the record, oldest try first, and cannot be changed there"() {
        given:
        def recorded = RecordedConsult.of('claude', DecisionScope.TASK, AT, live)

        when:
        recorded.denials().add(FIRST)

        then:
        thrown(UnsupportedOperationException)
        recorded.denials() == [FIRST, SECOND]
        live.denials() == [FIRST, SECOND]

        where:
        live << [
            new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), null, USAGE, [FIRST, SECOND]),
            new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), USAGE, [FIRST, SECOND]),
            new ConsultOutcome.CannotConsult(UntrustedText.factory('down'), USAGE, [FIRST, SECOND])
        ]
    }

    // FR20 of fix-egress-denial-channel: a live outcome's and a record's list are copies of the caller's
    def "a consult's denials are copied from the list they were built from"() {
        given:
        def source = [FIRST]
        def live = new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), USAGE, source)
        def recorded = new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('x')), source)

        when:
        source << SECOND

        then:
        live.denials() == [FIRST]
        recorded.denials() == [FIRST]
    }

    // FR9, D8 as amended 2026-12-07: the scope the consult was issued with rides the record beside the author
    def "the outcome is recorded with the scope #scope it was issued with"() {
        expect:
        RecordedConsult.of('claude', scope, AT, new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), USAGE, [])).scope() == scope

        where:
        scope << DecisionScope.values()
    }

    // FR5, D12: the outcome kinds are closed, one per live kind
    def "the recorded kinds are exactly the three live kinds"() {
        expect:
        RecordedConsult.Outcome.permittedSubclasses*.simpleName as Set ==
                ConsultOutcome.permittedSubclasses*.simpleName as Set
    }

    // FR5: a record that names no author, or an outcome without the text it exists to carry, is refused
    def "a blank #component is refused"() {
        when:
        build()

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == "${component} must not be blank"

        where:
        component | build
        'RecordedConsult.author' | {
            new RecordedConsult(' ', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('x')), [])
        }
        'RecordedConsult.Decided.chosen' | {
            new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent(' ')), null)
        }
        'RecordedConsult.CannotDecide.reason' | {
            new RecordedConsult.CannotDecide(UntrustedText.agent(''))
        }
        'RecordedConsult.CannotConsult.reason' | {
            new RecordedConsult.CannotConsult(UntrustedText.factory(' '))
        }
    }

    // NFR-R1, D12: the request a round raised carries no consult; consulted() adds one, the request unchanged
    def "a request carries no consult until its consult is recorded on it"() {
        given:
        def consult = new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])

        when:
        def recorded = REQUEST.consulted(consult)

        then:
        REQUEST.consult() == null
        recorded.consult() == consult
        recorded.question() == REQUEST.question()
        recorded.options() == REQUEST.options()
        recorded == new Stop.DecisionNeeded(REQUEST.question(), REQUEST.options(), consult)
    }

    // FR6, NFR-R1, D12: the escalation a recorded stop raises names its consult; a stop with none raises none
    def "the escalation of a stop #what carries #history"() {
        expect:
        StopEscalation.of(stop).get() ==
                new EscalationReport.DecisionNeeded(REQUEST.question(), REQUEST.options(), expected)

        where:
        what | stop || expected
        'with no consult' | REQUEST || []
        'with a recorded consult' | REQUEST.consulted(cannot()) || [cannot()]
        history = expected.isEmpty() ? 'an empty history' : 'that consult as its history'
    }

    // FR6, NFR-R1, D12: a recorded stop re-raised from the state names the arbiter's reason
    def "the escalation re-raised from a state's last round names the recorded consult's reason"() {
        given:
        def record = AttemptRecords.of(0,
                AttemptRecord.Result.DECISION_NEEDED, AT, [], ExecutorUsage.none(), [], REQUEST.consulted(cannot()))
        def state = StartStates.at(AttemptRecords.STAGE).recordConsultedRound(record, ExecutorVersions.none())

        when:
        def report = StopEscalation.recorded(state).get() as EscalationReport.DecisionNeeded

        then:
        (report.consults()[0].outcome() as RecordedConsult.CannotDecide).reason().forLog() == 'no rule'
        report.consults()[0].author() == 'claude'
    }

    private static RecordedConsult cannot() {
        new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])
    }
}
