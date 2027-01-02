package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Duration

/**
 * FR12, NFR-R2, NFR-O2 of add-decision-arbiter (design D14): a consult is issued through the run's
 * retry owner, binding a judge box of its own per try, so a consult whose box the runtime could not
 * create is consulted in a second box, and one whose every try failed on its environment cannot
 * consult with a reason that counts the tries. A failure outside the environment is consulted once.
 */
class ConsultRoundRetrySpec extends ConsultRoundSpecBase {

    private ConsultOutcome consult(FreshBoxSource boxes) {
        def dialect = new FakeDialect()
        consults(AgentCheckBinding.inFreshBoxes(runners(dialect), boxes), dialect, PipelineLaw.ofContent(['rules.md': RULES]))
        .consult(round(AttemptCommitWorkspaces.at('a' * 40)), REQUEST)
    }

    // Scenario: executor/infrastructure-retry / A consult whose box did not start is consulted in a second box
    def "FR12, NFR-R2: a consult whose first box was not created is consulted in a second box, the verdict the second try's"() {
        given:
        def logs = LogCaptureSupport.attach(InfrastructureRetry, Level.DEBUG)

        when:
        def outcome = consult(failingFirst(1))

        then: 'two materializes, one consult issued to the agent, its decision the one outcome'
        asked == ['a' * 40, 'a' * 40]
        released == ['a' * 40]
        agentLaunches.size() == 1
        (outcome as ConsultOutcome.Decided).chosen().wording().forLog() == 'keep it'

        and: 'one retry line, in the decision role'
        logs.list*.argumentArray*.toList() == [
            [
                'decision',
                'claude',
                'environment',
                2,
                Duration.ofSeconds(2)
            ]
        ]

        cleanup:
        logs.detach()
    }

    def "FR12, NFR-O2: a consult whose three boxes were not created cannot consult, its reason counting the tries"() {
        when:
        def outcome = consult(failingFirst(3))

        then:
        asked.size() == 3
        agentLaunches.isEmpty()
        (outcome as ConsultOutcome.CannotConsult).reason().forLog().contains('environment: after 3 tries: ')
    }

    def "FR12: a consult whose box failed its self-check is consulted once"() {
        when:
        def outcome = consult(failingFirst(3, Unavailability.SELF_CHECK_FAILED))

        then:
        asked.size() == 1
        outcome instanceof ConsultOutcome.CannotConsult
    }
}
