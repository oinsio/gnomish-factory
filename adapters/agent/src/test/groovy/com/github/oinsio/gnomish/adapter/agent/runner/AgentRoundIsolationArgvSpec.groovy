package com.github.oinsio.gnomish.adapter.agent.runner

import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The repo-policy isolation one {@link AgentRoundRunner} round applies from its dialect's describe
 * ({@link IsolationArgv}; FR5, NFR-S2 of harden-verification-integrity, design D4): the declared flags
 * appended to the dialect's argv, each once, the declared variable naming a directory the factory made
 * for the round in the environment's scratch area, holding its settings file and nothing else; and a
 * describe declaring neither refused before anything starts. The run through the Claude dialect and
 * the host round source is {@code AgentRoundIsolationSpec}'s.
 */
@Timeout(60)
class AgentRoundIsolationArgvSpec extends Specification {

    static final String REFUSAL = "agent executor 'fake': its describe declares no repo-policy isolation: neither a" +
    ' configuration-directory variable nor a policy-disabling flag'

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    RunnerFixture fixture

    def setup() {
        fixture = new RunnerFixture(workspace: workspace, stderrParent: stderrParent)
    }

    // FR5: the runner is the one place a describe-declared flag reaches the argv — appended after the
    //     dialect's own words, in declared order, once each
    def "FR5: the declared flags are appended to the dialect's argv, each once, in declared order"() {
        given:
        fixture.dialect.policyFlags = [
            '--no-repo-policy',
            '--user-settings-only'
        ]

        when:
        def result = fixture.start(RunnerFixture.request(Role.TRANSFORM), RunnerFixture.exited(0, 'done\n'))

        then:
        result.status() == Status.COMPLETED
        fixture.agentLaunches*.command() == [
            [
                'fake-agent',
                'transform',
                '--no-repo-policy',
                '--user-settings-only'
            ]
        ]
    }

    // NFR-S2: the directory the variable names is the factory's, made for this round in the scratch
    //     area, outside the working copy, holding the factory's settings file only when the CLI starts
    def "NFR-S2: the declared variable names a fresh directory in the scratch area holding only the factory's settings"() {
        given:
        Map<String, String> found = [:]

        when:
        def result = fixture.start(RunnerFixture.request(Role.TRANSFORM), RunnerFixture.exited(0, 'done\n')) { Path answer, Path err ->
            def directory = Path.of(fixture.agentLaunches.last().environment()['FAKE_CONFIG_DIR'])
            found.directory = directory.toString()
            found.entries = Files.list(directory).withCloseable {
                it.collect {
                    it.fileName.toString()
                }.sort().join(',')
            }
            found.settings = Files.readString(directory.resolve(IsolationArgv.SETTINGS_FILE))
        }

        then:
        result.status() == Status.COMPLETED
        found.entries == 'settings.json'
        found.settings == '{}\n'
        Path.of(found.directory).parent == answerParent()
        !Path.of(found.directory).startsWith(workspace)
    }

    // NFR-S2: no round is handed a directory an earlier round used
    def "NFR-S2: two rounds of one runner's dialect are handed two directories"() {
        given: 'one CLI per round: the fixture hands out the launch numbered after the launches so far'
        def agents = [
            RunnerFixture.exited(0, 'done\n'),
            RunnerFixture.exited(0, 'done\n')
        ]

        when:
        fixture.startEach(RunnerFixture.request(Role.TRANSFORM), agents)
        fixture.startEach(RunnerFixture.request(Role.TRANSFORM), agents)

        then:
        fixture.agentLaunches.collect {
            it.environment()['FAKE_CONFIG_DIR']
        }.toSet().size() == 2
    }

    // FR5: a describe may declare its isolation by a variable alone, or by flags alone
    def "FR5: a describe declaring #declared alone is applied as declared"() {
        given:
        fixture.dialect.configDirVariable = variable
        fixture.dialect.policyFlags = flags

        when:
        def result = fixture.start(RunnerFixture.request(Role.TRANSFORM), RunnerFixture.exited(0, 'done\n'))

        then:
        result.status() == Status.COMPLETED
        fixture.agentLaunches.first().command() == ['fake-agent', 'transform'] + flags
        fixture.agentLaunches.first().environment().containsKey('FAKE_CONFIG_DIR') == (variable != null)

        where:
        declared | variable | flags
        'the variable' | 'FAKE_CONFIG_DIR' | []
        'a flag' | null | ['--no-repo-policy']
    }

    // Scenario: verification/verification-hardening / Executor without isolation fields is refused
    // FR5, D4: a dialect whose describe declares no isolation is not run against the working copy's
    //     policy files: in every role the round is refused before any process starts — the verdict and
    //     decision roles' working-copy git run included — and before anything is written into the
    //     environment; the environment sees no call at all, and no round scratch directory is made
    def "FR5: a #role round of a describe declaring neither a variable nor a flag is refused, naming the executor, with no process and no write"() {
        given:
        fixture.dialect.configDirVariable = null
        def environment = Mock(TaskExecutionEnvironment)

        when:
        def result = fixture.runner(environment, fixture.equipment()).start(RunnerFixture.request(role))

        then: 'the environment is never touched: no exec, no file, no scratch path, no sealed tree'
        0 * environment._

        and:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.REFUSED
        result.reason().raw() == REFUSAL
        fixture.dialect.rendered.isEmpty()
        Files.list(stderrParent).withCloseable {
            it.count()
        } == 0

        where:
        role << [
            Role.TRANSFORM,
            Role.VERDICT,
            Role.DECISION
        ]
    }

    /** The scratch area the runner names its fresh answer files in: the directory's own parent. */
    private Path answerParent() {
        Path.of(fixture.agentLaunches.last().environment()['GNOMISH_ANSWER_FILE']).parent
    }
}
