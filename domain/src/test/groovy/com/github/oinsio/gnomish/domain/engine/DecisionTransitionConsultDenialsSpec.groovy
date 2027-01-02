package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * FR20 of fix-egress-denial-channel (design D20): the NeedsDecision transition keeps a consult's
 * denials on the asking round's record of the consult, never in the round's own denials list nor in
 * any check's, and the decision built from the record, the round briefed with it and the escalation
 * report a consult that did not decide raises are what they would be without the denials.
 */
class DecisionTransitionConsultDenialsSpec extends DecisionTransitionSpecBase {

    static final Denial REFUSED = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null),
    new DenialIdentity('start-1', '1'))

    // Scenario: sandbox/sandbox-egress / A refused consult shows its denial
    def "FR20: a decided consult's denial rides the asking round's record of the consult, and no other list"() {
        given:
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), CONSULT_USAGE,
                [REFUSED])

        when:
        run(pipeline(stage('plan')))

        then: 'the asking round, as committed, carries the denial on its consult'
        def asking = persistence.entries[0].state.attempts()[0]
        (asking.stop() as Stop.DecisionNeeded).consult().denials() == [REFUSED]

        and: "neither the round's own denials list nor any check's carries it"
        asking.denials().isEmpty()
        asking.checkResults().every { it.denials().isEmpty() }
        persistence.entries[1].state.attempts()[0].denials().isEmpty()
        persistence.entries[1].state.attempts()[0].checkResults().every {
            it.denials().isEmpty()
        }
    }

    // Scenario: sandbox/sandbox-egress / A consult's denial changes no decision
    def "FR20, D15: a decided consult's denial changes neither the decision nor the round briefed with it"() {
        given:
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), CONSULT_USAGE,
                [REFUSED])

        when:
        def outcome = run(pipeline(stage('plan')))

        then: 'the decision is the one the same record without the denial builds'
        def asked = persistence.entries[0].state.attempts()[0].stop() as Stop.DecisionNeeded
        def bare = asked.consulted(withoutDenials(asked.consult()))
        Decision decision = arbiter.recorded[0].decision
        decision == DecisionBuilder.consulted('plan', bare).get()

        and: 'the next round is briefed with that decision alone, and the stage goes on as without the denial'
        executor.requests[1].context() == CONTEXT.withDecision(decision)
        outcome instanceof TaskOutcome.Completed
    }

    // Scenario: sandbox/sandbox-egress / A consult's denial changes no decision
    def "FR20, D15: a consult that could not decide escalates the report it would raise without its denial, but for the record"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, [REFUSED])

        when:
        def outcome = run(pipeline(stage('plan')))

        then: 'the report differs from the denial-free one only in the record the consult carries'
        def report = outcome.report() as EscalationReport.DecisionNeeded
        report.consults()*.denials() == [[REFUSED]]
        new EscalationReport.DecisionNeeded(report.question(), report.options(), report.consults().collect {
            withoutDenials(it)
        },
        report.capReached()) == new EscalationReport.DecisionNeeded(UntrustedText.agent('Keep the old endpoint?'),
        ConsultOptions.ofGnome([
            UntrustedText.agent('keep it'),
            UntrustedText.agent('remove it')
        ]), [
            new RecordedConsult('claude', DecisionScope.TASK, clock.instant(), new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it')),
            [])
        ])

        and: 'the round is recorded unburned and nothing is decided, as without the denial'
        outcome.finalState().attemptsUsed() == 0
        arbiter.recorded.isEmpty()
    }

    private static RecordedConsult withoutDenials(RecordedConsult consult) {
        new RecordedConsult(consult.author(), consult.scope(), consult.at(), consult.outcome(), [])
    }
}
