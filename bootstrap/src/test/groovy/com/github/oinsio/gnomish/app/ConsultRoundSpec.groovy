package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.executorcontract.Policy
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The arbiter consult as one {@code decision} request through the registry's check half (FR7, NFR-S2,
 * NFR-R2, design D2 of add-decision-arbiter): {@link ConsultRound} resolves the stage's {@code
 * decisions.executor} block in the run's registry — here the {@code claude} entry on the host — and
 * sends one read-only request whose question carries the frozen rules and the request as delimited
 * data, mapped through the one consult mapping.
 */
class ConsultRoundSpec extends ConsultRoundSpecBase {

    // FR7, NFR-S2, D2: one read-only decision request to the block's check half, its question the
    //     frozen rules and the request as data, its options the request's own; the choice decides
    // Scenario: pipeline/decision-arbiter / Gnome edits to the rules have no effect
    def "FR7: a consult sends one read-only decision request under the frozen rules and decides on an offered option"() {
        given:
        def dialect = new FakeDialect()

        when:
        def outcome = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).consult(round(copy()), REQUEST)

        then: 'one launch: a read-only decision with the block\'s settings and the request\'s options'
        agentLaunches.size() == 1
        def sent = dialect.rendered.first()
        sent.role() == Role.DECISION
        sent.policy() instanceof Policy.ReadOnly
        sent.settings().path('model').asText() == 'opus'
        sent.settings().path('effort').asText() == 'high'
        sent.roleInputs().options() == ['keep it', 'remove it']

        and: 'the question is the frozen rules after the delimited request, never the working copy\'s rewrite'
        stdins[0].contains(RULES)
        stdins[0].indexOf('Keep the old endpoint?') <stdins[0].indexOf(RULES)
        stdins[0].contains('the widget body')
        !stdins[0].contains('TAMPERED')

        and: 'the decision carries the request\'s own option and the rationale'
        def decided = outcome as ConsultOutcome.Decided
        decided.chosen().wording().is(REQUEST.options().gnome()[0])
        decided.rationale().forLog() == 'rule 1'
    }

    // FR4, D4 through the round: a choice outside the options is the arbiter's cannot-decide, named
    def "FR7: a choice outside the offered options cannot decide, naming the consult executor"() {
        given:
        def dialect = new FakeDialect()
        chosen = '{"kind":"select","chosen":"delete everything","ranking":["delete everything"]}'

        when:
        def outcome = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).consult(round(copy()), REQUEST)

        then:
        def reason = (outcome as ConsultOutcome.CannotDecide).reason().forLog()
        reason.contains("consult executor 'claude'")
        reason.contains('none of the options')
    }

    // FR7, D2: the runner's working-copy check refuses a decision run that wrote, so a consult that
    //     changed the copy decides nothing
    def "FR7: a consult that changed the working copy decides nothing"() {
        given:
        def dialect = new FakeDialect()
        afterStatus = CLEAN + '? planted.txt\u0000'

        when:
        def outcome = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).consult(round(copy()), REQUEST)

        then:
        agentLaunches.size() == 1
        !(outcome instanceof ConsultOutcome.Decided)
        outcome.reason().forLog().contains('planted.txt')
    }

    // NFR-R2, D5: rules the frozen law could not read are the consult's infrastructure failure, found
    //     before anything is bound or launched; so is a stage that declares no section
    def "NFR-R2: #what cannot consult and launches nothing"() {
        given:
        def dialect = new FakeDialect()

        when:
        def outcome = consults(onHost(dialect), dialect, PipelineLaw.ofContent(law)).consult(round(copy(), decisions), REQUEST)

        then:
        agentLaunches.isEmpty()
        gitCalls == 0
        (outcome as ConsultOutcome.CannotConsult).reason().forLog().contains(reason)

        where:
        what | law | decisions || reason
        'unreadable rules' | [:] | DECISIONS || "the decision rules of stage 'plan' cannot be read"
        'a stage with no decisions section' | ['rules.md': RULES] | null || "stage 'plan' declares no decisions section"
    }

    // FR9 of add-signal-transitions, D16: the arbiter is offered the whole typed list, and its choice keeps its origin
    def "FR9 of add-signal-transitions: the consult offers the law's options after the gnome's and a chosen one keeps its signal"() {
        given:
        def dialect = new FakeDialect()
        def law = new ConsultOption.Law(UntrustedText.manifest('Return the plan'), new Signal('plan-invalid'))
        def request = new Stop.DecisionNeeded(REQUEST.question(), new ConsultOptions(REQUEST.options().gnome(), [law]), null)
        chosen = '{"kind":"select","chosen":"Return the plan"}'

        when:
        def outcome = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).consult(round(copy()), request)

        then:
        dialect.rendered.first().roleInputs().options() == [
            'keep it',
            'remove it',
            'Return the plan'
        ]
        (outcome as ConsultOutcome.Decided).chosen() == law
    }
}
