package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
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

    /** A source whose judge boxes are host environments under {@link #root}, recording each commit. */
    private FreshBoxSource judgeBoxes(List<String> asked, List<String> released) {
        [
            freshBox: { String commit, List<String> egress ->
                throw new IllegalStateException('a consult never asks for a verification box')
            },
            judgeBox: { String commit, List<String> egress ->
                asked << commit
                def box = new HostTaskExecutionEnvironment(Files.createDirectories(root.resolve("box-${asked.size()}")),
                        new VirtualClock(), TestChildEnvironment.hostAllowlist(), consultLaunch)
                box.materialize('box', null)
                new CheckEnvironmentSource.Acquired() {
                            TaskExecutionEnvironment environment() {
                                box
                            }

                            void close() {
                                released << commit
                                box.dispose()
                            }
                        }
            }
        ] as FreshBoxSource
    }

    // Scenario: pipeline/decision-arbiter / Live box is not exposed
    // FR7, D3: the consult's box is the judge box of the round's snapshot commit — the commit the run's
    //     round cell recorded for the round that stopped — one per consult, released when it ends
    def "FR7, D3: each consult of a sandboxed round gets a judge box of its own at the round's snapshot commit"() {
        given: 'the run\'s round cell, its round closed by a snapshot that carries the decision request'
        def cell = new CurrentRound()
        cell.open(RoundToken.of('1' * 40))
        cell.snapshotted('2' * 40, RoundClose.VERIFIABLE)
        def dialect = new FakeDialect()
        List<String> asked = []
        List<String> released = []
        def consults = consults(AgentCheckBinding.inFreshBoxes(runners(dialect), judgeBoxes(asked, released)), dialect,
                PipelineLaw.ofContent(['rules.md': RULES]))
        def round = round(new RecordedAttemptCommitWorkspace(cell))

        when: 'two consults of the round'
        def first = consults.consult(round, REQUEST)
        def second = consults.consult(round, REQUEST)

        then: 'two judge boxes, each at the snapshot commit, each released, and the round box never named'
        asked == ['2' * 40, '2' * 40]
        released == asked
        [first, second].every {
            it instanceof ConsultOutcome.Decided
        }
    }

    // FR7, D3: the environment lives for the one consult, and its release runs on the exception path too
    def "FR7, D3: a consult whose request throws still releases its judge box"() {
        given:
        def dialect = new FakeDialect()
        List<String> asked = []
        List<String> released = []
        launchFailure = new Error('the launch died')

        when:
        consults(AgentCheckBinding.inFreshBoxes(runners(dialect), judgeBoxes(asked, released)), dialect,
                PipelineLaw.ofContent(['rules.md': RULES])).consult(round(AttemptCommitWorkspaces.at('a' * 40)), REQUEST)

        then:
        def thrown = thrown(Error)
        thrown.is(launchFailure)
        released == ['a' * 40]
    }
}
