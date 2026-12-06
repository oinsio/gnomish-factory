package com.github.oinsio.gnomish.e2e.paidsmoke

import com.github.oinsio.gnomish.adapter.agent.claude.ClaudeEnvironment
import com.github.oinsio.gnomish.e2e.E2eGitTree
import com.github.oinsio.gnomish.e2e.E2eProcessHarness
import com.github.oinsio.gnomish.e2e.E2eProcessResult
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The repo-policy isolation on the stock {@code claude} binary (task 8.2 of
 * harden-verification-integrity; FR5, NFR-S2, design D4, D8): one real {@code gnomish run},
 * host-bound, in a working copy whose committed {@code .claude/settings.json} tries to widen the agent
 * — a {@code SessionStart} hook that leaves a marker file, extra allowed tools and {@code
 * bypassPermissions}. The CLI is reached through {@link ArgvRecorder}, so every assertion reads the
 * argv the factory built and the CLI's own events.
 *
 * <p>The effect asserted: the executor round's argv carries {@code --setting-sources=user} once (the
 * runner's) and the policy compilation's MCP flag once, the CLI starts no hook and leaves no marker,
 * and its session runs in the factory's permission mode. A control launch runs the same argv without
 * the isolation flag and with no configuration-directory variable in the same working copy, with the
 * same credential variables ({@link PaidSmokeCredentials#allowlist}), and the marker appears — so the
 * probe is live, and its absence above is the isolation's doing.
 *
 * <p>The asserted round's transcript, scrubbed by {@link ReferenceDumpScrubber}, overwrites the
 * committed {@code stream-json-reference/repo-policy-isolation.reference.json}, which {@code
 * ClaudeRepoPolicyIsolationReplaySpec} replays in every build.
 *
 * <p>One open question is <b>recorded, not asserted</b>, as {@code PAID-SMOKE 8.2} lines: whether
 * the CLI still finds a login the operator made under {@code HOME} (on macOS, in the keychain) once
 * the round's configuration-directory variable points elsewhere. A second run with no credential
 * variable reports the CLI's {@code apiKeySource}, whether the round's {@code result} is an error,
 * and its text: a completed round there means the CLI found the operator's login anyway.
 *
 * <p>Credentials reach a round only through the describe's credential variables (NFR-S2), so the
 * asserted run needs one of {@link ClaudeEnvironment#SECRETS} in the environment that starts {@code
 * paidSmokeTest}; without one the spec fails at setup with the names to set ({@link
 * PaidSmokeCredentials#required}).
 *
 * <p>Runs only under {@code paidSmokeTest}; spends real money.
 *
 * <p>Implements FR5, NFR-S2 of harden-verification-integrity.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
class PaidSmokeRepoPolicyIsolationSpec extends Specification {

    static final String FIXTURE = 'paid-smoke-repo-policy'

    static final String MARKER = 'repo-policy-hook-ran'

    static final String ISOLATION_FLAG = '--setting-sources=user'

    static final String MCP_FLAG = '--strict-mcp-config'

    static final String PROMPT = 'Create a file named hello.txt containing the single line hello with the Write tool.'

    @Shared
    @TempDir
    Path scratch

    @Shared
    Path realBinary

    @Shared
    Path project

    @Shared
    E2eProcessResult run

    @Shared
    ArgvRecorder.Round executor

    def setupSpec() {
        realBinary = ArgvRecorder.realBinary()
        Map<String, String> credentials = PaidSmokeCredentials.required()
        project = hostProject()
        def recorder = ArgvRecorder.create(realBinary, Files.createDirectories(scratch.resolve('recorder')))
        run = runFactory(project, recorder, credentials)
        executor = recorder.rounds().find { it.argvMode() == 'acceptEdits' }
        report('run exit code', run.exitCode())
        report('executor round', executor)
    }

    // Scenario: verification/verification-hardening / Settings file in the working copy changes nothing
    def "FR5, NFR-S2: a widening .claude/settings.json changes nothing on the real CLI under the round's isolation"() {
        expect: 'the factory launched the executor round with each isolation flag once'
        executor != null
        executor.argv.count(ISOLATION_FLAG) == 1
        executor.argv.count(MCP_FLAG) == 1

        and: 'the CLI started no hook and the working copy\'s hook left no marker'
        executor.init() != null
        executor.events.findAll {
            it.type == 'system' && (it.subtype as String)?.startsWith('hook_')
        }.isEmpty()
        !Files.exists(project.resolve(MARKER))

        and: 'the session runs in the factory\'s mode, not the settings file\'s bypassPermissions'
        executor.init().permissionMode == 'acceptEdits'

        and: 'the round did its work'
        executor.result() != null
        Files.exists(project.resolve('hello.txt'))

        when: 'the transcript that showed the effect is recorded for the replay spec'
        record(executor)

        then:
        Files.size(PaidSmokeReferenceDumpSpec.referenceDumpDir().resolve('repo-policy-isolation.reference.json')) > 0
    }

    def "D4: without the isolation the same working copy's hook runs (the probe is live)"() {
        given: 'a fresh copy of the working copy and the executor argv with the isolation flag removed'
        assert executor != null
        Path box = hostProject()
        List<String> command = [realBinary.toString()] + executor.argv.findAll {
            it != ISOLATION_FLAG
        }

        when:
        // real-time-wiring: the real CLI runs on the wall clock; the time source is not the subject here.
        def clock = InstantSource.system()
        def handle = PaidSmokeAgentLauncher.launch(command, box, clock, PROMPT, PaidSmokeCredentials.allowlist())
        handle.output().stream().withReader(StandardCharsets.UTF_8.name()) {
            it.readLines()
        }
        handle.waitForExitOrTimeout(Duration.ofSeconds(90), clock)

        then: 'the CLI read the working copy\'s settings and ran its hook'
        Files.exists(box.resolve(MARKER))
    }

    def "NFR-S2: whether an operator's login under HOME reaches a round with no credential variable (recorded)"() {
        given:
        Path bare = hostProject()
        def recorder = ArgvRecorder.create(realBinary, Files.createDirectories(scratch.resolve('recorder-no-credentials')))

        when:
        def result = runFactory(bare, recorder, [:])
        def round = recorder.rounds().find { it.argvMode() == 'acceptEdits' }

        then: 'nothing is asserted about the answer; the lines below are the record'
        true

        cleanup:
        report('Q keychain: run exit code', result?.exitCode())
        report('Q keychain: round launched', round != null)
        report('Q keychain: apiKeySource', round?.init()?.apiKeySource)
        report('Q keychain: result is_error', round?.result()?.is_error)
        report('Q keychain: result text', round?.result()?.result)
        report('Q keychain: round wrote hello.txt (a login was found)', Files.exists(bare.resolve('hello.txt')))
    }

    private static Path hostProject() {
        Path copy = E2eGitTree.copyOf(FIXTURE)
        E2eProcessHarness.projectConfig(copy, 'factory:\n  bindings:\n    default: host\n')
        copy
    }

    private static E2eProcessResult runFactory(Path dir, ArgvRecorder recorder, Map<String, String> env) {
        new E2eProcessHarness().run(dir, [
            "--dir=${dir}".toString(),
            '--task=create hello.txt',
            '--mode=in-place',
            "--factory.agent-cli-binary=${recorder.script}".toString()
        ], [], false, env)
    }

    private void record(ArgvRecorder.Round round) {
        String sessionId = round.init()?.session_id ?: 'unknown-session'
        List<String> scrubbed = round.lines.collect {
            ReferenceDumpScrubber.scrub(it, project.toString(), sessionId, 'repo-policy')
        }
        Files.write(PaidSmokeReferenceDumpSpec.referenceDumpDir().resolve('repo-policy-isolation.reference.json'), scrubbed, StandardCharsets.UTF_8)
    }

    private static void report(String what, Object value) {
        println "PAID-SMOKE 8.2 | ${what}: ${value}"
    }
}
