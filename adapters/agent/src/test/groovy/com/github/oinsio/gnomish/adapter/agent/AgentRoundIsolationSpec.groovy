package com.github.oinsio.gnomish.adapter.agent

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.agent.AgentProgressListener
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.testfixtures.standin.StandInLog
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR5, NFR-S2, M2 of harden-verification-integrity (design D4): a host agent stage round, run as a
 * run wires it ({@link ClaudeStages}: the Claude dialect through the agent round runner, over the host
 * round source), points the CLI's configuration directory at a directory the factory made for that
 * round and passes the describe's repo-policy-disabling flag. The fake agent ({@code
 * agent-config-state}) records its argv, {@code CLAUDE_CONFIG_DIR}, {@code HOME} and two credentials,
 * lists the directory as it found it, then writes a state file into it and a {@code
 * .claude/settings.json} granting every tool into the working copy — what a gnome would leave for its
 * next attempt.
 */
@Timeout(60)
class AgentRoundIsolationSpec extends Specification {

    private static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'Do the thing.'])

    @TempDir
    Path workspaceDir

    /** Where the agent stand-in's per-run link and its records live — apart from the workspace. */
    @TempDir
    Path standInDir

    /** A home the operator logged the agent CLI in under. */
    @TempDir
    Path operatorHome

    def clock = new VirtualClock()

    Path agent

    def setup() {
        Files.writeString(workspaceDir.resolve('instructions.md'), 'Do the thing.')
        agent = StandIn.link(standInDir.resolve('plain-round'), 'agent-config-state')
    }

    // Scenario: verification/verification-hardening / Settings file in the working copy changes nothing
    def "M2: attempt 2 after a widening .claude/settings.json runs with attempt 1's argv and a factory config directory"() {
        given:
        def executor = executor(TestChildEnvironment.hostAllowlist())

        when:
        executor.execute(request(0))
        executor.execute(request(1))
        def (first, second) = StandInLog.blocks(agent)

        then: 'attempt 1 left a working-copy settings file granting every tool'
        Files.readString(workspaceDir.resolve('.claude/settings.json')).contains('bypassPermissions')

        and: 'attempt 2 carries the policy-disabling flags, each once, in an argv equal to attempt 1'
        def argv = StandInLog.argv(second)
        argv.count('--setting-sources=user') == 1
        argv.count('--strict-mcp-config') == 1
        argv == StandInLog.argv(first)

        and: 'its configuration directory is the factory\'s own, outside the working copy, not attempt 1\'s'
        def directory = valueOf(second, 'CLAUDE_CONFIG_DIR')
        directory != valueOf(first, 'CLAUDE_CONFIG_DIR')
        !Path.of(directory).startsWith(workspaceDir)
    }

    // Scenario: verification/verification-hardening / The CLI's own state does not outlive the round
    def "NFR-S2: each round's configuration directory starts with the factory's settings file only and leaves with the round"() {
        given:
        def executor = executor(TestChildEnvironment.hostAllowlist())

        when:
        executor.execute(request(0))
        executor.execute(request(1))
        def (first, second) = StandInLog.blocks(agent)

        then: 'attempt 1 wrote its state file, yet attempt 2 found only what the factory wrote'
        listings() == [
            ['settings.json'],
            ['settings.json']
        ]

        and: 'neither directory outlived its round'
        [first, second].every {
            !Files.exists(Path.of(valueOf(it, 'CLAUDE_CONFIG_DIR')))
        }
    }

    // Scenario: verification/verification-hardening / A login under the operator's home is not carried into the round
    def "NFR-S2: a login under the operator's home is not copied into the round, whose credentials are the declared variables"() {
        given: 'an agent CLI login under the operator\'s home, and the API key the factory\'s secrets hold'
        Files.createDirectories(operatorHome.resolve('.claude'))
        Files.writeString(operatorHome.resolve('.claude/.credentials.json'), '{"claudeAiOauth":{"accessToken":"t"}}')
        Files.writeString(operatorHome.resolve('.claude.json'), '{"oauthAccount":{}}')
        def values = [PATH: System.getenv('PATH'), HOME: operatorHome.toString(), ANTHROPIC_API_KEY: 'sk-declared']
        def executor = executor(ChildEnvAllowlist.of([], [], TestChildEnvironment.valuesOf(values)))

        when:
        executor.execute(request(0))
        def round = StandInLog.blocks(agent).first()

        then: 'the configuration directory is not under that home and holds no copy of the login'
        !Path.of(valueOf(round, 'CLAUDE_CONFIG_DIR')).startsWith(operatorHome)
        listings() == [['settings.json']]

        and: 'the declared credential that resolves reaches the round, and no other'
        valueOf(round, 'ANTHROPIC_API_KEY') == 'sk-declared'
        round['CLAUDE_CODE_OAUTH_TOKEN'] == 'unset'
    }

    private StageExecutor executor(ChildEnvAllowlist childEnv) {
        ClaudeStages.executor(new FactoryProperties('factory-01', agent.toString(), null, null), clock, LAW,
                { event -> } as AgentProgressListener, childEnv)
    }

    private StageExecutor.Request request(int attempt) {
        def request = FakeAgentSupport.requestFor(workspaceDir)
        new StageExecutor.Request(request.context(), request.stage(), new DirectoryWorkspace(workspaceDir), attempt, [], new EntryExplanation.NoReason())
    }

    /** The entries each round found in its configuration directory, in round order. */
    private List<List<String>> listings() {
        def blocks = [[]]
        Path.of("${agent}.config-listing").toFile().readLines().each {
            it == StandInLog.END_OF_BLOCK ? blocks << [] : blocks.last() << it
        }
        blocks.dropRight(1)
    }

    /** A recorded variable's value, without the brackets the stand-in writes around it. */
    private static String valueOf(Map<String, String> block, String name) {
        def recorded = block[name]
        assert recorded?.startsWith('[') && recorded.endsWith(']'): "${name} was not set: ${recorded}"
        recorded[1..-2]
    }
}
