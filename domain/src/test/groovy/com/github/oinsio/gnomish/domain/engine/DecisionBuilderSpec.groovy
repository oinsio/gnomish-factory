package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The one builder of a decision (design D4 as amended 2026-11-21, D8 row "The question a decision
 * answers" of extract-agent-round-runner): the stage comes from the position, the question and its
 * options from the consumed outcome's report — only when that report is a decision request — and
 * the reply, the author and the instant are the caller's.
 *
 * <p>FR9, NFR-R2 of extract-agent-round-runner.
 */
class DecisionBuilderSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-11-21T10:00:00Z')

    private static final EscalationReport.DecisionNeeded ASKED = new EscalationReport.DecisionNeeded(
    UntrustedText.agent('Refactor or patch?'),
    ConsultOptions.ofGnome([
        UntrustedText.agent('refactor'),
        UntrustedText.agent('patch')
    ]))

    // FR9: the stage is the one the position names — at a gate the stage that passed, none past the end
    def "a decision at #position is scoped to stage #stage"() {
        when:
        def decision = DecisionBuilder.answering(RuleFreeLaw.DEFINITION, position, null, [], 'go on', HumanAuthor.TRACKER, AT).decision()

        then:
        decision.stage() == stage
        decision.body() == 'go on'
        decision.author() == 'tracker'
        decision.time() == AT
        decision.scope() == DecisionScope.TASK
        // D8 (second amendment of 2026-12-07) of add-decision-arbiter: a reply without the line overrules none
        decision.supersedes() == null

        where:
        position || stage
        new Position.AtStage('build') || 'build'
        new Position.AwaitingApproval('review') || 'review'
        new Position.PipelineEnd() || null
    }

    // FR9: the reply to a decision request records the question and options it answers
    def "a reply to a decision request records the question and options of the consumed report"() {
        when:
        def decision = DecisionBuilder.answering(RuleFreeLaw.DEFINITION, new Position.AtStage('build'), ASKED, [], 'refactor', HumanAuthor.OPERATOR, AT).decision()

        then:
        decision.answers() == ASKED
        decision.answers().question().forLog() == 'Refactor or patch?'
        decision.answers().options().gnome()*.forLog() == ['refactor', 'patch']
        decision.body() == 'refactor'
        decision.author() == 'operator'
    }

    // FR9: a reply to any other escalation, or to no recorded outcome, records no question
    def "a reply consuming #report records no question"() {
        expect:
        DecisionBuilder.answering(RuleFreeLaw.DEFINITION, new Position.AtStage('build'), report, [], 'retry', HumanAuthor.TRACKER, AT).decision().answers() == null

        where:
        report << [
            new EscalationReport.AttemptsExhausted(3),
            null
        ]
    }

    // FR6 of add-decision-arbiter: a consult history is the escalation's; the decision records the request only
    def "a reply to an escalation carrying consults records the question and options without them"() {
        given:
        def consulted = new EscalationReport.DecisionNeeded(ASKED.question(), ASKED.options(),
                [
                    new RecordedConsult('claude', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])
                ])

        when:
        def decision = DecisionBuilder.answering(RuleFreeLaw.DEFINITION, new Position.AtStage('build'), consulted, [], 'patch', HumanAuthor.TRACKER, AT).decision()

        then:
        decision.answers() == ASKED
        decision.answers().consults().isEmpty()
    }

    private static Stop.DecisionNeeded asked(RecordedConsult.Outcome outcome, DecisionScope scope = DecisionScope.TASK) {
        new Stop.DecisionNeeded(ASKED.question(), ASKED.options()).consulted(new RecordedConsult('claude', scope, AT, outcome, []))
    }

    // FR9, D8 as amended 2026-12-07 of add-decision-arbiter: a human's decision is always task-wide,
    //     whatever the consumed request's consults recorded
    def "a human's reply consuming a request whose consult was #scope-scoped is task-scoped"() {
        given:
        def consulted = new EscalationReport.DecisionNeeded(ASKED.question(), ASKED.options(),
                [
                    new RecordedConsult('claude', scope, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])
                ])

        expect:
        DecisionBuilder.answering(RuleFreeLaw.DEFINITION, new Position.AtStage('build'), consulted, [], 'patch', HumanAuthor.TRACKER, AT).decision().scope() == DecisionScope.TASK

        where:
        scope << DecisionScope.values()
    }

    // FR9, D7, D8 as amended 2026-12-07 of add-decision-arbiter: a consult's decision takes the recorded
    //     consult's scope, the one the stage's section named when the consult was issued
    def "a decided consult recorded with scope #scope makes a decision with that scope"() {
        expect:
        DecisionBuilder.consulted('build', asked(new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('refactor')), null), scope))
                .get().scope() == scope

        where:
        scope << DecisionScope.values()
    }

    // Scenario: git/git-task-persistence / Arbiter decision attributed
    // FR5, D4, D7, D12 of add-decision-arbiter: a consult's decision is built from the recorded stop — the
    //     chosen option, its rationale beneath, the recorded author and instant
    def "a decided consult's decision is the chosen option#suffix, authored and timed as recorded"() {
        when:
        def decision = DecisionBuilder.consulted('build', asked(new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('refactor')), rationale)))

        then:
        decision.isPresent()
        decision.get().body() == body
        decision.get().stage() == 'build'
        decision.get().author() == 'claude'
        decision.get().time() == AT
        decision.get().answers() == ASKED
        // D8 (second amendment of 2026-12-07) of add-decision-arbiter: an arbiter never overrules a record
        decision.get().supersedes() == null

        where:
        rationale || body | suffix
        UntrustedText.agent('rule 2 says') || 'refactor\n\nRationale: rule 2 says' | ' with its rationale'
        null || 'refactor' | ' alone when it gave no rationale'
        UntrustedText.agent('  ') || 'refactor' | ' alone when its rationale is blank'
    }

    // NFR-R1, D12 of add-decision-arbiter: only a recorded decided consult makes a decision
    def "a stop recording #what makes no decision"() {
        expect:
        DecisionBuilder.consulted('build', stop).isEmpty()

        where:
        what | stop
        'no consult' | new Stop.DecisionNeeded(ASKED.question(), ASKED.options())
        'a consult that could not decide' | asked(new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')))
        'a consult that could not be consulted' | asked(new RecordedConsult.CannotConsult(UntrustedText.factory('down')))
    }
}
