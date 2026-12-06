package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files

/**
 * The arbiter consult in a run with boxes (FR7, NFR-R2, design D2, D3 of add-decision-arbiter): the
 * {@code claude} entry's check half binds a judge box of its own at the round's commit, released when
 * the consult ends; a box that cannot be built is the consult's infrastructure failure.
 */
class ConsultRoundBoxSpec extends ConsultRoundSpecBase {

    // FR7, D3: in a run with boxes the consult runs in a judge box of its own at the round's commit, released when it ends
    def "FR7: in a run with boxes the consult runs in a judge box at the round's commit and releases it"() {
        given:
        def dialect = new FakeDialect()
        List<String> asked = []
        int released = 0
        def box = new HostTaskExecutionEnvironment(Files.createDirectories(root.resolve('box')), new VirtualClock(),
                TestChildEnvironment.hostAllowlist(), consultLaunch)
        box.materialize('box', null)
        FreshBoxSource boxes = [
            judgeBox: { String commit, List<String> egress ->
                asked << commit
                new CheckEnvironmentSource.Acquired() {
                            TaskExecutionEnvironment environment() {
                                box
                            }

                            void close() {
                                released++
                            }
                        }
            }
        ] as FreshBoxSource

        when:
        def outcome = consults(AgentCheckBinding.inFreshBoxes(runners(dialect), boxes), dialect,
                PipelineLaw.ofContent(['rules.md': RULES])).consult(round(AttemptCommitWorkspaces.at('a' * 40)), REQUEST)

        then:
        asked == ['a' * 40]
        released == 1
        outcome instanceof ConsultOutcome.Decided
    }

    // NFR-R2: a box that cannot be materialized is the consult's infrastructure failure, not a throw
    def "NFR-R2: a consult whose box cannot be materialized cannot consult"() {
        given:
        def dialect = new FakeDialect()
        FreshBoxSource boxes = [
            judgeBox: { String commit, List<String> egress ->
                throw new IllegalStateException('docker is down')
            }
        ] as FreshBoxSource

        when:
        def outcome = consults(AgentCheckBinding.inFreshBoxes(runners(dialect), boxes), dialect,
                PipelineLaw.ofContent(['rules.md': RULES])).consult(round(AttemptCommitWorkspaces.at('a' * 40)), REQUEST)

        then:
        agentLaunches.isEmpty()
        (outcome as ConsultOutcome.CannotConsult).reason().forLog().contains('docker is down')
    }
}
